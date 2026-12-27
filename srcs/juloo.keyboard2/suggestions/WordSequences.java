package juloo.keyboard2.suggestions;

import android.content.Context;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Remember which words the user types after an other. The data is private, it
    is excluded from backups and is deleted when the option is turned off.

    As in [UserDictionary], words that are in no dictionary are pending until
    the sequence is typed again.

    Each line of the file is the previous word followed by a TAB and by an entry
    in the format of [UserDictionary]. */
public final class WordSequences
{
  /** The least used sequences are forgotten when there are more. */
  static final int MAX_SEQUENCES = 10000;
  static final int MAX_WORD_LENGTH = 40;
  /** Sequences below this score were typed only once or long ago. */
  static final double FREQUENT_SCORE = 1.5;

  private static volatile WordSequences _instance;

  private final File _file;
  private final UserDictionary.Clock _clock;
  /** Indexed by the lowercase previous word. */
  private final Map<String, ArrayList<UserDictionary.Entry>> _followers =
    new HashMap<String, ArrayList<UserDictionary.Entry>>();
  private int _count = 0;
  private boolean _dirty = false;

  /** [null] until loaded or if the option is turned off. */
  public static WordSequences instance() { return _instance; }

  /** Slow, must not be called from the main thread. Does nothing while the
      device is locked after a reboot or if already loaded. */
  public static synchronized void load(Context context)
  {
    if (_instance != null || !UserDictionary.is_storage_unlocked(context))
      return;
    try { _instance = new WordSequences(file(context), UserDictionary.SYSTEM_CLOCK); }
    catch (IOException e) {} // Don't overwrite the file, try again later.
  }

  /** Delete everything that was learned. */
  public static synchronized void delete(Context context)
  {
    _instance = null;
    if (UserDictionary.is_storage_unlocked(context))
      file(context).delete();
  }

  private static File file(Context context)
  {
    return new File(context.getNoBackupFilesDir(), "word_sequences.txt");
  }

  /** Only for tests. */
  static void set_instance(WordSequences s) { _instance = s; }

  WordSequences(File file, UserDictionary.Clock clock) throws IOException
  {
    _file = file;
    _clock = clock;
    if (!_file.exists())
      return;
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(
            new FileInputStream(_file), StandardCharsets.UTF_8)))
    {
      String line;
      while ((line = reader.readLine()) != null)
      {
        String[] fields = line.split("\t");
        if (fields.length != 4 || !can_learn(fields[0]) || !can_learn(fields[1]))
          continue;
        UserDictionary.Entry e =
          UserDictionary.Entry.of_usage(fields[1], fields[2], fields[3]);
        if (e != null)
          put(fields[0], e);
      }
    }
  }

  /** Numbers are never learned as they might be sensitive. */
  static boolean can_learn(String word)
  {
    boolean has_letter = false;
    for (int i = 0; i < word.length();)
    {
      int c = word.codePointAt(i);
      if (Character.isLetter(c))
        has_letter = true;
      else if (c != '\'')
        return false;
      i += Character.charCount(c);
    }
    return has_letter && word.length() <= MAX_WORD_LENGTH;
  }

  /** The user typed [word] after [previous]. [known] is whether [word] is in a
      dictionary. The change is written to the file by [flush()]. */
  public synchronized void record(String previous, String word, boolean known)
  {
    if (!can_learn(previous) || !can_learn(word))
      return;
    long now = _clock.now();
    UserDictionary.Entry old = find(previous, word);
    boolean seen = old != null && !(old.pending
        && now - old.last_used > UserDictionary.PENDING_LIFETIME_MS);
    put(previous, new UserDictionary.Entry(word,
          (seen ? old.score_at(now) : 0.) + 1., now, !known && !seen));
    _dirty = true;
  }

  /** Words typed after [previous], the most used first. If [frequent] is
      [true], return the words that were typed several times, otherwise return
      the others. */
  public synchronized List<String> followers(String previous, boolean frequent)
  {
    List<String> results = new ArrayList<String>();
    List<UserDictionary.Entry> entries = _followers.get(key(previous));
    if (entries == null)
      return results;
    final long now = _clock.now();
    List<UserDictionary.Entry> sorted = new ArrayList<UserDictionary.Entry>(entries);
    sort(sorted, now);
    for (UserDictionary.Entry e : sorted)
      if (!e.pending && (e.score_at(now) >= FREQUENT_SCORE) == frequent)
        results.add(e.word);
    return results;
  }

  /** Can be called from any thread. */
  public void flush()
  {
    synchronized (_file)
    {
      List<String> lines = new ArrayList<String>();
      synchronized (this)
      {
        if (!_dirty)
          return;
        remove_least_used();
        for (Map.Entry<String, ArrayList<UserDictionary.Entry>> f : _followers.entrySet())
          for (UserDictionary.Entry e : f.getValue())
            lines.add(f.getKey() + "\t" + e.to_line());
        _dirty = false;
      }
      if (!write(lines))
        synchronized (this) { _dirty = true; }
    }
  }

  private boolean write(List<String> lines)
  {
    File temporary = new File(_file.getPath() + ".tmp");
    try
    {
      try (FileOutputStream stream = new FileOutputStream(temporary))
      {
        BufferedWriter writer = new BufferedWriter(
            new OutputStreamWriter(stream, StandardCharsets.UTF_8));
        for (String line : lines)
        {
          writer.write(line);
          writer.newLine();
        }
        writer.flush();
        stream.getFD().sync();
      }
      return temporary.renameTo(_file);
    }
    catch (IOException e) { return false; }
    finally { temporary.delete(); }
  }

  private static String key(String previous)
  {
    return previous.toLowerCase(Locale.ROOT);
  }

  private UserDictionary.Entry find(String previous, String word)
  {
    List<UserDictionary.Entry> entries = _followers.get(key(previous));
    if (entries != null)
      for (UserDictionary.Entry e : entries)
        if (e.word.equalsIgnoreCase(word))
          return e;
    return null;
  }

  /** Replace the entry for the same word. */
  private void put(String previous, UserDictionary.Entry e)
  {
    ArrayList<UserDictionary.Entry> entries = _followers.get(key(previous));
    if (entries == null)
    {
      entries = new ArrayList<UserDictionary.Entry>(1);
      _followers.put(key(previous), entries);
    }
    UserDictionary.Entry old = find(previous, e.word);
    if (old != null)
      entries.remove(old);
    else
      _count++;
    entries.add(e);
  }

  /** Leave some room to not do that every time. */
  private void remove_least_used()
  {
    if (_count <= MAX_SEQUENCES)
      return;
    long now = _clock.now();
    List<UserDictionary.Entry> all = new ArrayList<UserDictionary.Entry>();
    for (List<UserDictionary.Entry> entries : _followers.values())
      all.addAll(entries);
    sort(all, now);
    double min_score = all.get(MAX_SEQUENCES * 9 / 10).score_at(now);
    _count = 0;
    for (java.util.Iterator<ArrayList<UserDictionary.Entry>> it =
        _followers.values().iterator(); it.hasNext();)
    {
      List<UserDictionary.Entry> entries = it.next();
      for (int i = entries.size() - 1; i >= 0; i--)
        if (entries.get(i).score_at(now) <= min_score)
          entries.remove(i);
      _count += entries.size();
      if (entries.isEmpty())
        it.remove();
    }
  }

  private static void sort(List<UserDictionary.Entry> entries, final long now)
  {
    Collections.sort(entries, new Comparator<UserDictionary.Entry>()
        {
          public int compare(UserDictionary.Entry a, UserDictionary.Entry b)
          { return Double.compare(b.score_at(now), a.score_at(now)); }
        });
  }
}
