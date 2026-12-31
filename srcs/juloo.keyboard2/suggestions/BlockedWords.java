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
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Words of the installed dictionaries that the user doesn't want to see. Words
    are blocked separately for each dictionary. The case matters: blocking "Das"
    doesn't block "das".

    Each line of the file is the name of a dictionary, a TAB and a word. */
public final class BlockedWords
{
  private static volatile BlockedWords _instance;

  private final File _file;
  /** Indexed by dictionary name. The sets are never modified, they are replaced
      when a word is added or removed. */
  private final Map<String, Set<String>> _words = new TreeMap<String, Set<String>>();

  /** [null] until the device is unlocked. */
  public static BlockedWords instance() { return _instance; }

  /** Do nothing while the device is locked after a reboot or if already
      loaded. */
  public static synchronized void init(Context context)
  {
    if (_instance != null || !UserDictionary.is_storage_unlocked(context))
      return;
    try { _instance = new BlockedWords(new File(context.getFilesDir(), "blocked_words.txt")); }
    catch (IOException e) {} // Don't overwrite the file, try again later.
  }

  /** Only for tests. */
  static void set_instance(BlockedWords b) { _instance = b; }

  BlockedWords(File file) throws IOException
  {
    _file = file;
    if (!_file.exists())
      return;
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(
            new FileInputStream(_file), StandardCharsets.UTF_8)))
    {
      String line;
      while ((line = reader.readLine()) != null)
      {
        String[] fields = line.split("\t");
        if (fields.length == 2)
          _words.put(fields[0], with(of(fields[0]), fields[1], true));
      }
    }
  }

  /** The words blocked in a dictionary. The result must not be modified. */
  public synchronized Set<String> of(String dict_name)
  {
    Set<String> words = (dict_name == null) ? null : _words.get(dict_name);
    return (words == null) ? Collections.<String>emptySet() : words;
  }

  /** Every blocked word, as pairs of a dictionary name and a word. */
  public synchronized List<String[]> all()
  {
    List<String[]> results = new ArrayList<String[]>();
    for (Map.Entry<String, Set<String>> e : _words.entrySet())
      for (String word : e.getValue())
        results.add(new String[] { e.getKey(), word });
    return results;
  }

  /** Like [all] in the alphabetical order of the user's language. */
  public List<String[]> sorted()
  {
    List<String[]> results = all();
    final Collator collator = Collator.getInstance();
    // The sort is stable, the same word stays ordered by dictionary.
    Collections.sort(results, new Comparator<String[]>()
        {
          public int compare(String[] a, String[] b)
          { return collator.compare(a[1], b[1]); }
        });
    return results;
  }

  /** Block or unblock a word. Returns [false] if nothing changed or if the
      change couldn't be saved. */
  public synchronized boolean set_blocked(String dict_name, String word, boolean blocked)
  {
    Set<String> before = of(dict_name);
    if (dict_name == null || word.length() == 0 || before.contains(word) == blocked)
      return false;
    _words.put(dict_name, with(before, word, blocked));
    if (save())
      return true;
    _words.put(dict_name, before);
    return false;
  }

  private static Set<String> with(Set<String> words, String word, boolean present)
  {
    Set<String> results = new TreeSet<String>(words);
    if (present) results.add(word);
    else results.remove(word);
    return results;
  }

  private boolean save()
  {
    File temporary = null;
    try
    {
      temporary = File.createTempFile(".blocked_words", ".tmp",
          _file.getAbsoluteFile().getParentFile());
      try (FileOutputStream stream = new FileOutputStream(temporary))
      {
        BufferedWriter writer = new BufferedWriter(
            new OutputStreamWriter(stream, StandardCharsets.UTF_8));
        for (String[] entry : all())
        {
          writer.write(entry[0] + "\t" + entry[1]);
          writer.newLine();
        }
        writer.flush();
        stream.getFD().sync();
      }
      return temporary.renameTo(_file);
    }
    catch (IOException | SecurityException e) { return false; }
    finally
    {
      if (temporary != null && temporary.exists())
        temporary.delete();
    }
  }
}
