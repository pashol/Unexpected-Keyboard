package juloo.keyboard2.suggestions;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.Build.VERSION;
import android.os.UserManager;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;

/** Persistent, user-managed words for the suggestion row.

    A word typed for the first time is only remembered as pending, it becomes
    part of the dictionary when it is typed again. This avoids suggesting typos.
    Words are ranked by how often and how recently they were used.

    Each line of the file is either:
    - [word], a word that was never used since it was added
    - [word TAB score TAB last_used], a word with its usage
    - [word TAB ? TAB last_used], a pending word */
public final class UserDictionary
{
  /** The score of a word is halved every time this duration elapses. */
  static final long SCORE_HALF_LIFE_MS = 60L * 24 * 3600 * 1000;
  /** Pending words are forgotten if they are not typed again in the meantime. */
  static final long PENDING_LIFETIME_MS = 30L * 24 * 3600 * 1000;
  static final int MAX_PENDING = 500;
  private static final String PENDING_MARK = "?";

  private static volatile UserDictionary _instance;
  private final File _file;
  private final Clock _clock;
  /** Sorted alphabetically. Contains the pending words. */
  private final ArrayList<Entry> _words = new ArrayList<Entry>();
  private final Object _words_lock = new Object();
  /** Serializes durable writes without blocking candidate lookups. */
  private final Object _mutation_lock = new Object();
  /** Whether [_words] reflects the content of [_file]. */
  private boolean _loaded = false;
  /** Whether [_words] has changes that are not in [_file]. Protected by
      [_words_lock]. */
  private boolean _dirty = false;

  /** Do nothing while the device is locked after a reboot, as the file is not
      accessible. [instance()] is [null] until this is called again. */
  public static synchronized void init(Context context)
  {
    if (_instance == null && is_storage_unlocked(context))
      _instance = new UserDictionary(new File(context.getFilesDir(), "user_words.txt"));
  }

  public static boolean is_storage_unlocked(Context context)
  {
    if (VERSION.SDK_INT < 24)
      return true;
    UserManager um = (UserManager)context.getSystemService(Context.USER_SERVICE);
    return um == null || um.isUserUnlocked();
  }

  public static UserDictionary instance()
  {
    return _instance;
  }

  UserDictionary(File file)
  {
    this(file, SYSTEM_CLOCK);
  }

  UserDictionary(File file, Clock clock)
  {
    _file = file;
    _clock = clock;
    load();
  }

  File file()
  {
    return _file;
  }

  /** Pending words are not part of the dictionary. */
  public boolean contains(String word)
  {
    synchronized (_words_lock)
    {
      int index = index_of(_words, word);
      return index >= 0 && !_words.get(index).pending;
    }
  }

  /** Like [contains] but the case must be the same. */
  public boolean contains_exactly(String word)
  {
    synchronized (_words_lock)
    {
      int index = index_of(_words, word);
      return index >= 0 && !_words.get(index).pending
        && _words.get(index).word.equals(word);
    }
  }

  /** Add a word without waiting for it to be typed again. */
  public boolean add(String word)
  {
    synchronized (_mutation_lock)
    {
      if (!ensure_loaded())
        return false;
      ArrayList<Entry> words = snapshot();
      if (!add_to(words, word) || !persist(words))
        return false;
      replace_words(words);
      return true;
    }
  }

  /** The user typed [word]. Unknown words are added to the dictionary the
      second time they are used or right away if [confirmed] is true. Returns
      [true] if the word was added to the dictionary. Except in that case, the
      change is not written to the file until [flush()] is called. */
  public boolean record_use(String word, boolean confirmed)
  {
    word = valid_word(word);
    if (word == null)
      return false;
    long now = _clock.now();
    synchronized (_words_lock)
    {
      int index = index_of(_words, word);
      if (index >= 0 && !_words.get(index).pending)
      {
        Entry e = _words.get(index);
        _words.set(index, new Entry(e.word, e.score_at(now) + 1., now, false));
        _dirty = true;
        return false;
      }
    }
    synchronized (_mutation_lock)
    {
      if (!ensure_loaded())
        return false;
      ArrayList<Entry> words = snapshot();
      remove_expired(words, now);
      int index = index_of(words, word);
      boolean added = confirmed || index >= 0;
      if (index >= 0)
        words.remove(index);
      insert(words, new Entry(word, 1., now, !added));
      if (added && !persist(words))
        return false;
      replace_words(words);
      if (!added)
        synchronized (_words_lock) { _dirty = true; }
      return added;
    }
  }

  /** Write the changes made by [record_use]. Can be called from any thread. */
  public void flush()
  {
    synchronized (_mutation_lock)
    {
      ArrayList<Entry> words;
      synchronized (_words_lock)
      {
        if (!_dirty)
          return;
        _dirty = false;
        words = new ArrayList<Entry>(_words);
      }
      if (!(_loaded || !_file.exists()) || !persist(words))
        synchronized (_words_lock) { _dirty = true; }
    }
  }

  public boolean remove(String word)
  {
    synchronized (_mutation_lock)
    {
      if (!ensure_loaded())
        return false;
      ArrayList<Entry> words = snapshot();
      int index = index_of(words, word);
      if (index < 0)
        return false;
      words.remove(index);
      if (!persist(words))
        return false;
      replace_words(words);
      return true;
    }
  }

  /** The word equal to [prefix] comes first, then the words starting with
      [prefix], then the same while ignoring diacritics. The most used words
      are first in each group. */
  public String[] find_prefix(String prefix, int max_count)
  {
    if (max_count <= 0)
      return new String[0];
    String folded_prefix = Suggestions.apply_substitutions(prefix);
    ArrayList<Entry> results = new ArrayList<Entry>();
    ArrayList<Entry> prefixed = new ArrayList<Entry>();
    ArrayList<Entry> folded = new ArrayList<Entry>();
    for (Entry e : snapshot())
    {
      if (e.pending)
        continue;
      if (e.word.equalsIgnoreCase(prefix))
        results.add(e);
      else if (e.word.regionMatches(true, 0, prefix, 0, prefix.length()))
        prefixed.add(e);
      else if (Suggestions.apply_substitutions(e.word).startsWith(folded_prefix))
        folded.add(e);
    }
    sort_by_score(prefixed);
    sort_by_score(folded);
    results.addAll(prefixed);
    results.addAll(folded);
    String[] words = new String[Math.min(max_count, results.size())];
    for (int i = 0; i < words.length; i++)
      words[i] = results.get(i).word;
    return words;
  }

  /** Words with the same score stay in alphabetical order. */
  private void sort_by_score(ArrayList<Entry> words)
  {
    final long now = _clock.now();
    Collections.sort(words, new Comparator<Entry>()
        {
          public int compare(Entry a, Entry b)
          { return Double.compare(b.score_at(now), a.score_at(now)); }
        });
  }

  public int exportTo(ContentResolver resolver, Uri uri)
  {
    String[] words = snapshot_words();
    try (OutputStream stream = resolver.openOutputStream(uri))
    {
      if (stream == null)
        return -1;
      write_lines(stream, Arrays.asList(words));
      return words.length;
    }
    catch (IOException | SecurityException e) { return -1; }
  }

  public int importFrom(ContentResolver resolver, Uri uri, boolean replace)
  {
    try (InputStream stream = resolver.openInputStream(uri))
    {
      if (stream == null)
        return -1;
      return import_stream(stream, replace);
    }
    catch (IOException | SecurityException e) { return -1; }
  }

  int import_lines(Iterable<String> lines, boolean replace)
  {
    synchronized (_mutation_lock)
    {
      if (!replace && !ensure_loaded())
        return -1;
      ArrayList<Entry> words = replace ? new ArrayList<Entry>() : snapshot();
      int added = 0;
      for (String line : lines)
      {
        // Only the words are imported if the file contains the usage.
        Entry e = Entry.parse(line);
        if (e != null && !e.pending && add_to(words, e.word))
          added++;
      }
      if (!persist(words))
        return -1;
      replace_words(words);
      return added;
    }
  }

  private int import_stream(InputStream stream, boolean replace)
  {
    ArrayList<String> lines = new ArrayList<String>();
    try (BufferedReader reader = new BufferedReader(
        new InputStreamReader(stream, strict_utf8_decoder())))
    {
      String line;
      while ((line = reader.readLine()) != null)
        lines.add(line);
    }
    catch (IOException e) { return -1; }
    return import_lines(lines, replace);
  }

  private void load()
  {
    try (InputStream stream = new FileInputStream(_file))
    {
      import_stream_without_persist(stream);
      _loaded = true;
    }
    catch (IOException | SecurityException e) { }
  }

  /** Try again to load the file if it couldn't be read before. Returns [false]
      if the file exists but can't be read, it must not be overwritten. */
  private boolean ensure_loaded()
  {
    if (!_loaded)
      load();
    return _loaded || !_file.exists();
  }

  private void import_stream_without_persist(InputStream stream) throws IOException
  {
    try (BufferedReader reader = new BufferedReader(
        new InputStreamReader(stream, StandardCharsets.UTF_8)))
    {
      String line;
      while ((line = reader.readLine()) != null)
        add_without_persist(line);
    }
  }

  private void add_without_persist(String line)
  {
    Entry e = Entry.parse(line);
    if (e == null)
      return;
    synchronized (_words_lock)
    {
      if (index_of(_words, e.word) < 0)
        insert(_words, e);
    }
  }

  /** Add an unused word. It might have been pending. */
  private static boolean add_to(ArrayList<Entry> words, String word)
  {
    String normalized = valid_word(word);
    if (normalized == null)
      return false;
    int index = index_of(words, normalized);
    if (index >= 0)
    {
      if (!words.get(index).pending)
        return false;
      words.remove(index);
    }
    insert(words, new Entry(normalized, 0., 0, false));
    return true;
  }

  /** Insert while keeping [words] sorted. */
  private static void insert(ArrayList<Entry> words, Entry e)
  {
    int i = Collections.binarySearch(words, e, ALPHABETICAL);
    words.add(i < 0 ? -i - 1 : i, e);
  }

  /** Forget old pending words and make room for a new one. */
  private static void remove_expired(ArrayList<Entry> words, long now)
  {
    int pending = 0;
    int oldest = -1;
    for (int i = words.size() - 1; i >= 0; i--)
    {
      Entry e = words.get(i);
      if (!e.pending)
        continue;
      if (now - e.last_used > PENDING_LIFETIME_MS)
      {
        words.remove(i);
        oldest--; // Is after [i]
        continue;
      }
      pending++;
      if (oldest < 0 || e.last_used < words.get(oldest).last_used)
        oldest = i;
    }
    if (pending >= MAX_PENDING)
      words.remove(oldest);
  }

  private static CharsetDecoder strict_utf8_decoder()
  {
    return StandardCharsets.UTF_8.newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT);
  }

  private static String valid_word(String word)
  {
    if (word == null)
      return null;
    word = word.trim();
    if (word.indexOf('\t') >= 0) // Separator in the file
      return null;
    return word.length() >= 3 ? word : null;
  }

  /** Pending words are not included. */
  String[] snapshot_words()
  {
    ArrayList<String> words = new ArrayList<String>();
    for (Entry e : snapshot())
      if (!e.pending)
        words.add(e.word);
    return words.toArray(new String[words.size()]);
  }

  private ArrayList<Entry> snapshot()
  {
    synchronized (_words_lock)
    {
      return new ArrayList<Entry>(_words);
    }
  }

  /** Also marks the words as saved. */
  private void replace_words(ArrayList<Entry> words)
  {
    synchronized (_words_lock)
    {
      _words.clear();
      _words.addAll(words);
      _dirty = false;
    }
  }

  private static int index_of(ArrayList<Entry> words, String word)
  {
    if (word == null)
      return -1;
    for (int i = 0; i < words.size(); i++)
      if (words.get(i).word.equalsIgnoreCase(word))
        return i;
    return -1;
  }

  private boolean persist(ArrayList<Entry> words)
  {
    ArrayList<String> lines = new ArrayList<String>();
    for (Entry e : words)
      lines.add(e.to_line());
    File parent = _file.getAbsoluteFile().getParentFile();
    File temporary = null;
    try
    {
      temporary = File.createTempFile(".user_words", ".tmp", parent);
      try (FileOutputStream stream = new FileOutputStream(temporary))
      {
        write_lines(stream, lines);
        stream.getFD().sync();
      }
      if (!temporary.renameTo(_file))
        return false;
      _loaded = true;
      return true;
    }
    catch (IOException | SecurityException e) { return false; }
    finally
    {
      if (temporary != null && temporary.exists())
        temporary.delete();
    }
  }

  private static void write_lines(OutputStream stream, Iterable<String> lines) throws IOException
  {
    BufferedWriter writer = new BufferedWriter(
        new OutputStreamWriter(stream, StandardCharsets.UTF_8));
    for (String line : lines)
    {
      writer.write(line);
      writer.newLine();
    }
    writer.flush();
  }

  static interface Clock
  {
    /** In milliseconds since the epoch. */
    public long now();
  }

  static final Clock SYSTEM_CLOCK = new Clock()
  {
    public long now() { return System.currentTimeMillis(); }
  };

  private static final Comparator<Entry> ALPHABETICAL = new Comparator<Entry>()
  {
    public int compare(Entry a, Entry b)
    { return String.CASE_INSENSITIVE_ORDER.compare(a.word, b.word); }
  };

  static final class Entry
  {
    final String word;
    /** Number of uses, decreasing over time. Relative to [last_used]. */
    final double score;
    final long last_used;
    final boolean pending;

    Entry(String w, double s, long l, boolean p)
    { word = w; score = s; last_used = l; pending = p; }

    double score_at(long now)
    {
      // The clock might have been changed.
      double age = Math.max(0, now - last_used);
      return score * Math.pow(0.5, age / SCORE_HALF_LIFE_MS);
    }

    String to_line()
    {
      if (!pending && score == 0.)
        return word;
      return word + "\t" + (pending ? PENDING_MARK : String.valueOf(score))
        + "\t" + last_used;
    }

    /** Returns [null] if the word is invalid. An invalid usage is ignored. */
    static Entry parse(String line)
    {
      String[] fields = line.trim().split("\t");
      String word = valid_word(fields[0]);
      if (word == null)
        return null;
      Entry e = (fields.length == 3) ? of_usage(word, fields[1], fields[2]) : null;
      return (e != null) ? e : new Entry(word, 0., 0, false);
    }

    /** Returns [null] if the usage is invalid. */
    static Entry of_usage(String word, String score_field, String last_used_field)
    {
      try
      {
        boolean pending = score_field.equals(PENDING_MARK);
        double score = pending ? 1. : Double.parseDouble(score_field);
        long last_used = Long.parseLong(last_used_field);
        if (score >= 0. && score < Double.POSITIVE_INFINITY)
          return new Entry(word, score, last_used, pending);
      }
      catch (NumberFormatException e) { }
      return null;
    }
  }
}
