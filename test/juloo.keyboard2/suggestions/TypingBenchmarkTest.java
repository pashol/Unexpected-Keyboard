package juloo.keyboard2.suggestions;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import juloo.cdict.Cdict;
import juloo.keyboard2.Config;
import juloo.keyboard2.Utils;
import juloo.keyboard2.prediction.LatinimeDictionary;
import juloo.keyboard2.prediction.PredictionEngineController;
import org.junit.Assume;
import org.junit.Test;
import static org.junit.Assert.*;

/** Measure the quality of the suggestions with real dictionaries. Skipped
    unless started with [tools/typing_benchmark.sh]. The report is informative,
    there is no threshold. */
public class TypingBenchmarkTest
{
  /** Neighbors on the same row and the closest keys on the other rows. */
  static final String[] QWERTZ = {
    "qwa", "wqes", "ewrd", "retf", "trzg", "ztuh", "uzij", "iuok", "oipl",
    "poüö", "üpä", "asqy", "sadwx", "dsfec", "fdgrv", "gfhtb", "hgjzn", "jhkum",
    "kjli", "lköo", "ölpä", "äöü", "yxa", "xycs", "cxvd", "vcbf", "bvng",
    "nbmh", "mnj" };
  static final String[] QWERTY = {
    "qwa", "wqes", "ewrd", "retf", "trygh", "ytuh", "uyij", "iuok", "oipl",
    "pol", "asqz", "sadwx", "dsfec", "fdgrv", "gfhtb", "hgjyn", "jhkum",
    "kjli", "lko", "zxa", "xzcs", "cxvd", "vcbf", "bvng", "nbmh", "mnj" };

  final StringBuilder _report = new StringBuilder();

  @Test
  public void report() throws Exception
  {
    String dir = System.getenv("TYPING_BENCHMARK_DICTS");
    Assume.assumeTrue(dir != null);
    benchmark("de_CH", QWERTZ, null);
    benchmark("de_CH", QWERTZ, "de-CH.dict");
    benchmark("en_US", QWERTY, null);
    benchmark("en_US", QWERTY, "en.dict");
    sentences("de_CH", "de-CH.dict");
    sentences("en_US", "en.dict");
    together("de_CH", "de-CH.dict", "de_CH", "en_US", "gsw_CH");
    together("en_US", "en.dict", "de_CH", "en_US", "gsw_CH");
    examples("de_CH", "de-CH.dict", "nucht", "nivht", "nciht", "aich", "dsnn",
        "wiede", "komm", "arb", "grosswan");
    examples("en_US", "en.dict", "thst", "teh", "wjat", "tomor", "peop");
    personal_words();
    System.out.print(_report);
    Files.write(new File(System.getenv("TYPING_BENCHMARK_REPORT")).toPath(),
        _report.toString().getBytes("UTF-8"));
  }

  /** Predictions are disabled if [pack] is [null]. */
  void benchmark(String name, String[] neighbors, String pack) throws Exception
  {
    Cdict dict = load(name);
    Suggestions s = new_suggestions(dict);
    s.set_neighbors(neighbors_of(neighbors));
    LatinimeDictionary engine = enable_predictions(s, pack);
    List<String> words = new ArrayList<String>();
    int unknown = 0;
    for (String w : read_words(name + ".words"))
      if (Suggestions.find_typed_word(dict, w) != null) words.add(w);
      else unknown++;
    line("== %s%s: %d words (%d not in the dictionary)", name,
        (pack == null) ? "" : " with predictions", words.size(), unknown);
    line("%-22s %6s %7s %7s", "typed with", "cases", "space", "shown");
    Score[] scores = { new Score("no error"), new Score("neighbor key"),
      new Score("distant key"),
      new Score("swapped letters"), new Score("missing letter"),
      new Score("doubled letter"), new Score("missing diacritics"),
      new Score("first 3 letters"), new Score("first half") };
    for (String word : words)
    {
      String w = word.toLowerCase(Locale.ROOT);
      scores[0].add(s, w, word);
      for (String t : neighbor_typos(w, neighbors)) add_typo(scores[1], s, dict, t, word);
      for (String t : distant_typos(w, neighbors)) add_typo(scores[2], s, dict, t, word);
      for (String t : swaps(w)) add_typo(scores[3], s, dict, t, word);
      for (String t : deletions(w)) add_typo(scores[4], s, dict, t, word);
      for (String t : doublings(w)) add_typo(scores[5], s, dict, t, word);
      String plain = w.replace('ä', 'a').replace('ö', 'o').replace('ü', 'u');
      if (!plain.equals(w)) add_typo(scores[6], s, dict, plain, word);
      if (w.length() > 4) scores[7].add(s, w.substring(0, 3), word);
      if (w.length() > 7) scores[8].add(s, w.substring(0, (w.length() + 1) / 2), word);
    }
    for (Score score : scores)
      score.print();
    int kept = 0, total = 0;
    StringBuilder changed = new StringBuilder();
    for (String w : read_words(name + ".keep"))
    {
      if (Suggestions.find_typed_word(dict, w) != null)
        continue;
      total++;
      String r = space_result(s, w);
      if (r.equals(w)) kept++;
      else changed.append(' ').append(w).append("->").append(r);
    }
    line("unknown words kept by the space bar: %d of %d", kept, total);
    line("changed:%s", changed);
    line("");
    if (engine != null)
      engine.close();
  }

  /** Type the beginning of each word of realistic sentences. */
  void sentences(String name, String pack) throws Exception
  {
    Cdict dict = load(name);
    Suggestions plain = new_suggestions(dict);
    Suggestions predictions = new_suggestions(dict);
    LatinimeDictionary engine = enable_predictions(predictions, pack);
    line("== %s sentences, words of 4 letters or more", name);
    line("%-22s %6s %7s %7s", "typed with", "cases", "space", "shown");
    List<String> sentences = read_lines(name + ".sentences");
    Suggestions learned = new_suggestions(dict);
    learned.set_prediction_controller(predictions_controller(engine));
    learned._config.next_word_predictions_enabled = true;
    learned._config.learn_word_sequences = true;
    learned._config.editor_config = new juloo.keyboard2.EditorConfig();
    learned._config.editor_config.allow_learning = true;
    for (int letters = 0; letters <= 5; letters++)
    {
      Score with_learned = new Score(letters + " letters, learned");
      Score without = new Score(letters + " letters");
      Score with = new Score(letters + " letters, predict.");
      long time = 0, worst = 0;
      for (String sentence : sentences)
      {
        WordSequences.set_instance(learn_others(sentences, sentence));
        String[] words = sentence.split(" ");
        for (int i = 1; i < words.length; i++)
        {
          if (words[i].length() <= Math.max(letters, 3))
            continue;
          String typed = words[i].substring(0, letters).toLowerCase(Locale.ROOT);
          List<String> previous = Arrays.asList(words).subList(0, i);
          plain.currently_typed_word(typed, false, previous);
          without.add_result(plain, typed, words[i]);
          long start = System.nanoTime();
          predictions.currently_typed_word(typed, false, previous);
          long t = System.nanoTime() - start;
          time += t;
          worst = Math.max(worst, t);
          with.add_result(predictions, typed, words[i]);
          learned.currently_typed_word(typed, false, previous);
          with_learned.add_result(learned, typed, words[i]);
        }
      }
      without.print();
      with.print();
      with_learned.print();
      line("  %.2f ms on average, %.2f ms at most", time / 1e6 / with.cases, worst / 1e6);
    }
    WordSequences.set_instance(null);
    engine.close();
    line("");
  }

  /** What the space bar does with the beginning of words and with complete words
      when several languages are typed at the same time. */
  void together(String name, String pack, String... names) throws Exception
  {
    java.util.Map<String, Cdict> dicts = new java.util.TreeMap<String, Cdict>();
    for (String n : names)
      dicts.put(n, load(n));
    Suggestions alone = new_suggestions(dicts.get(name));
    Suggestions mixed = new_suggestions(dicts.get(name));
    LatinimeDictionary engine = enable_predictions(alone, pack);
    mixed.set_prediction_controller(predictions_controller(engine));
    line("== %s sentences, typed with %s", name, Arrays.toString(names));
    line("%-22s %6s %8s %8s %8s", "typed with", "cases", "right", "wrong", "shown");
    for (int letters = 2; letters <= 6; letters++)
      for (Suggestions s : new Suggestions[] { alone, mixed })
      {
        int cases = 0, right = 0, wrong = 0, shown = 0;
        StringBuilder changed = new StringBuilder();
        for (String sentence : read_lines(name + ".sentences"))
        {
          TypingLanguages languages = new TypingLanguages(dicts, name);
          if (s == mixed)
            s.set_languages(languages);
          String[] words = sentence.split(" ");
          for (int i = 1; i < words.length; i++)
          {
            languages.set_context(Arrays.asList(words).subList(0, i));
            if (!languages.current().equals(name))
              continue;
            // Complete words are typed in the last round.
            if (letters < 6 && words[i].length() <= Math.max(letters, 3))
              continue;
            String typed = (letters == 6) ? words[i] :
              words[i].substring(0, letters).toLowerCase(Locale.ROOT);
            s.currently_typed_word(typed, false, Arrays.asList(words).subList(0, i));
            cases++;
            if (contains(s.suggestions, words[i])) shown++;
            if (s.count == 0 || !s.can_replace_typed_word()
                || s.suggestions[0].equalsIgnoreCase(typed))
              continue;
            if (s.suggestions[0].equalsIgnoreCase(words[i])) right++;
            else
            {
              wrong++;
              if (letters == 6) changed.append(' ').append(typed).append("->").append(s.suggestions[0]);
            }
          }
        }
        line("%-22s %6d %7.1f%% %7.1f%% %7.1f%%",
            ((letters == 6) ? "complete" : letters + " letters")
            + ((s == alone) ? "" : ", together"), cases,
            100. * right / cases, 100. * wrong / cases, 100. * shown / cases);
        if (letters == 6)
          line("changed:%s", changed);
      }
    engine.close();
    line("");
  }

  /** What is learned from the other sentences. */
  static WordSequences learn_others(List<String> sentences, String excluded)
      throws Exception
  {
    WordSequences s = new WordSequences(new File("/nonexistent"),
        UserDictionary.SYSTEM_CLOCK);
    for (String sentence : sentences)
    {
      String[] words = sentence.split(" ");
      if (sentence != excluded)
        for (int i = 1; i < words.length; i++)
          s.record(words[i - 1], words[i], true);
    }
    return s;
  }

  static PredictionEngineController predictions_controller(LatinimeDictionary engine)
  {
    return new PredictionEngineController(true, engine, engine);
  }

  /** Typos that also are the beginning of a longer word. */
  void examples(String name, String pack, String... typed) throws Exception
  {
    Suggestions plain = new_suggestions(load(name));
    Suggestions predictions = new_suggestions(plain._config.current_dictionary);
    LatinimeDictionary engine = enable_predictions(predictions, pack);
    line("== %s examples: without | with predictions", name);
    for (String t : typed)
    {
      plain.currently_typed_word(t, false);
      predictions.currently_typed_word(t, false);
      line("%-10s %s | %s", t, Arrays.toString(plain.suggestions),
          Arrays.toString(predictions.suggestions));
    }
    engine.close();
    line("");
  }

  /** Replay a stream of words missing from the main dictionary, some of them
      mistyped. The words are used with very different frequencies. */
  void personal_words() throws Exception
  {
    String[] names = { "Andrea", "Andreas", "Andri", "Andrin", "Anna", "Annika",
      "Annina", "Marc", "Marcel", "Marco", "Maria", "Marina", "Mario", "Marius",
      "Martin", "Martina", "Sandra", "Sandro", "Stefan", "Stefanie", "Stefano",
      "Christa", "Christian", "Christina", "Christoph" };
    final long[] now = { 1700000000000L };
    UserDictionary.Clock clock = new UserDictionary.Clock()
    { public long now() { return now[0]; } };
    File dir = Files.createTempDirectory("typing-benchmark").toFile();
    UserDictionary before = new UserDictionary(new File(dir, "before.txt"), clock);
    UserDictionary after = new UserDictionary(new File(dir, "after.txt"), clock);
    Random random = new Random(1);
    java.util.Collections.shuffle(java.util.Arrays.asList(names), random);
    Set<String> typos = new LinkedHashSet<String>();
    int lookups = 0, found_before = 0, found_after = 0;
    for (int i = 0; i < 1000; i++)
    {
      now[0] += 3600 * 1000;
      // Few words are used often, most are rare.
      String name = names[(int)(names.length * Math.pow(random.nextDouble(), 2.5))];
      if (i >= 200)
      {
        lookups++;
        String prefix = name.substring(0, 3);
        if (contains(before.find_prefix(prefix, 2), name)) found_before++;
        if (contains(after.find_prefix(prefix, 2), name)) found_after++;
      }
      if (random.nextInt(20) == 0)
      {
        List<String> t = neighbor_typos(name.toLowerCase(Locale.ROOT), QWERTZ);
        name = t.get(random.nextInt(t.size()));
        typos.add(name);
      }
      before.add(name); // Words used to be learned right away and not ranked
      after.record_use(name, false);
    }
    int typos_before = 0, typos_after = 0;
    for (String t : typos)
    {
      if (before.contains(t)) typos_before++;
      if (after.contains(t)) typos_after++;
    }
    line("== personal dictionary (simulated)");
    line("%-40s %8s %8s", "", "before", "now");
    line("%-40s %7d%% %7d%%", "word shown after 3 letters",
        100 * found_before / lookups, 100 * found_after / lookups);
    line("%-40s %8d %8d", "typos learned, out of " + typos.size(), typos_before, typos_after);
  }

  /** Ignore typos that are words, they can't be recognized without context. */
  static void add_typo(Score score, Suggestions s, Cdict dict, String typo, String word)
  {
    String found = Suggestions.find_typed_word(dict, typo);
    if (found == null || found.equalsIgnoreCase(word))
      score.add(s, typo, word);
  }

  /** What the space bar enters when it is allowed to autocomplete. */
  static String space_result(Suggestions s, String typed)
  {
    s.currently_typed_word(typed, false);
    return s.count > 0 ? s.suggestions[0] : typed;
  }

  class Score
  {
    final String name;
    int cases = 0, space = 0, shown = 0;
    Score(String n) { name = n; }

    void add(Suggestions s, String typed, String word)
    {
      s.currently_typed_word(typed, false);
      add_result(s, typed, word);
    }

    void add_result(Suggestions s, String typed, String word)
    {
      cases++;
      if ((s.count > 0 ? s.suggestions[0] : typed).equalsIgnoreCase(word)) space++;
      if (contains(s.suggestions, word)) shown++;
    }

    void print()
    {
      if (cases > 0)
        line("%-22s %6d %6.1f%% %6.1f%%", name, cases, 100. * space / cases,
            100. * shown / cases);
    }
  }

  static boolean contains(String[] words, String word)
  {
    for (String w : words)
      if (w != null && w.equalsIgnoreCase(word))
        return true;
    return false;
  }

  static List<String> neighbor_typos(String w, String[] neighbors)
  {
    List<String> r = new ArrayList<String>();
    for (int i = 0; i < w.length(); i++)
      for (String n : neighbors)
        if (n.charAt(0) == w.charAt(i))
          for (int j = 1; j < n.length(); j++)
            r.add(w.substring(0, i) + n.charAt(j) + w.substring(i + 1));
    return r;
  }

  /** Replace each letter by a few keys that are not neighbors. */
  static List<String> distant_typos(String w, String[] neighbors)
  {
    List<String> r = new ArrayList<String>();
    for (int i = 0; i < w.length(); i++)
      for (int n = 0; n < neighbors.length; n++)
        if (neighbors[n].charAt(0) == w.charAt(i))
          for (int j = 7; j <= 21; j += 7)
          {
            char c = neighbors[(n + j) % neighbors.length].charAt(0);
            if (neighbors[n].indexOf(c) < 0)
              r.add(w.substring(0, i) + c + w.substring(i + 1));
          }
    return r;
  }

  /** The positions of the keys, not the neighbors used to make the typos. */
  static KeyNeighbors neighbors_of(String[] layout)
  {
    String[] rows = (layout == QWERTZ) ?
      new String[] { "qwertzuiopü", "asdfghjklöä", "yxcvbnm" } :
      new String[] { "qwertyuiop", "asdfghjkl", "zxcvbnm" };
    float[] offsets = { 0.f, 0.25f, 0.75f };
    KeyNeighbors n = new KeyNeighbors();
    for (int y = 0; y < rows.length; y++)
      for (int x = 0; x < rows[y].length(); x++)
        n.add(rows[y].charAt(x), x + offsets[y], y);
    return n;
  }

  static Set<String> swaps(String w)
  {
    Set<String> r = new LinkedHashSet<String>();
    for (int i = 0; i + 1 < w.length(); i++)
      if (w.charAt(i) != w.charAt(i + 1))
        r.add(w.substring(0, i) + w.charAt(i + 1) + w.charAt(i) + w.substring(i + 2));
    return r;
  }

  static Set<String> deletions(String w)
  {
    Set<String> r = new LinkedHashSet<String>();
    for (int i = 0; i < w.length(); i++)
      r.add(w.substring(0, i) + w.substring(i + 1));
    return r;
  }

  static Set<String> doublings(String w)
  {
    Set<String> r = new LinkedHashSet<String>();
    for (int i = 0; i < w.length(); i++)
      r.add(w.substring(0, i + 1) + w.substring(i));
    return r;
  }

  void line(String format, Object... args)
  {
    _report.append(String.format(Locale.ROOT, format, args)).append('\n');
  }

  static List<String> read_words(String name) throws Exception
  {
    List<String> r = new ArrayList<String>();
    for (String l : read_lines(name))
      r.addAll(Arrays.asList(l.split("\\s+")));
    return r;
  }

  static List<String> read_lines(String name) throws Exception
  {
    List<String> r = new ArrayList<String>();
    try (BufferedReader in = new BufferedReader(new InputStreamReader(
            new FileInputStream(new File("test/fixtures/typing", name)), "UTF-8")))
    {
      for (String l; (l = in.readLine()) != null;)
        if (!l.startsWith("#"))
          r.add(l.trim());
    }
    return r;
  }

  static LatinimeDictionary enable_predictions(Suggestions s, String pack)
      throws Exception
  {
    if (pack == null)
      return null;
    LatinimeDictionary engine = LatinimeDictionary.open(
        new File(System.getenv("TYPING_BENCHMARK_PACKS"), pack));
    s.set_prediction_controller(predictions_controller(engine));
    return engine;
  }

  static Cdict load(String name) throws Exception
  {
    File file = new File(System.getenv("TYPING_BENCHMARK_DICTS"), name + ".dict");
    byte[] data;
    try (GZIPInputStream in = new GZIPInputStream(new FileInputStream(file)))
    { data = Utils.read_all_bytes(in); }
    for (Cdict d : Cdict.of_bytes(data))
      if (d.name.equals("main"))
        return d;
    throw new Exception("No main dictionary in " + file);
  }

  static Suggestions new_suggestions(Cdict dict) throws Exception
  {
    // [Config] can't be constructed outside of Android.
    Class<?> unsafe_class = Class.forName("sun.misc.Unsafe");
    Field field = unsafe_class.getDeclaredField("theUnsafe");
    field.setAccessible(true);
    Method allocate = unsafe_class.getMethod("allocateInstance", Class.class);
    Config config = (Config)allocate.invoke(field.get(null), Config.class);
    config.current_dictionary = dict;
    Suggestions s = new Suggestions(null, config);
    s._enabled = true;
    return s;
  }
}
