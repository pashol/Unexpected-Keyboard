package juloo.keyboard2.suggestions;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import juloo.cdict.Cdict;
import org.junit.Assume;
import org.junit.Test;

/** Measure how well the language is recognized with real dictionaries and
    sentences. Skipped unless started with [tools/languages_benchmark.sh]. The
    report is informative, there is no threshold. */
public class TypingLanguagesBenchmarkTest
{
  final StringBuilder _report = new StringBuilder();

  @Test
  public void report() throws Exception
  {
    Assume.assumeTrue(System.getenv("LANGUAGES_BENCHMARK_REPORT") != null);
    line("%-22s %-7s | %s", "", "",
        "right (wrong) % of the time after 0..5 and all words, from the other language");
    for (String languages : System.getenv("LANGUAGES_BENCHMARK").split(" "))
    {
      Map<String, Cdict> dicts = new LinkedHashMap<String, Cdict>();
      for (String name : languages.split(","))
        dicts.put(name, TypingBenchmarkTest.load(name));
      for (String name : dicts.keySet())
      {
        recognition(languages, dicts, name);
        suggestions(dicts, name);
      }
    }
    String examples = System.getenv("LANGUAGES_EXAMPLES");
    if (examples != null)
      for (String e : examples.split(";"))
        example(e);
    System.out.print(_report);
    Files.write(new File(System.getenv("LANGUAGES_BENCHMARK_REPORT")).toPath(),
        _report.toString().getBytes("UTF-8"));
  }

  /** [example] is the names of the dictionaries, the current one first, and a
      text. Show the suggestions for the last word of the text. */
  void example(String example) throws Exception
  {
    String[] fields = example.trim().split(" ", 2);
    Map<String, Cdict> dicts = new LinkedHashMap<String, Cdict>();
    for (String name : fields[0].split(","))
      dicts.put(name, TypingBenchmarkTest.load(name));
    String[] words = fields[1].split(" ");
    TypingLanguages l = new TypingLanguages(dicts, fields[0].split(",")[0]);
    for (int i = 0; i < words.length; i++)
      l.set_context(context(words, i));
    Suggestions s = TypingBenchmarkTest.new_suggestions(dicts.get(l.current()));
    s.set_neighbors(TypingBenchmarkTest.neighbors_of(TypingBenchmarkTest.QWERTZ));
    s.set_languages(l);
    s.currently_typed_word(words[words.length - 1], false);
    line("%-40s %-7s %s%s", example.trim(), l.current(),
        java.util.Arrays.toString(s.suggestions),
        s.can_replace_typed_word() ? " (space bar)" : "");
  }

  static List<String[]> sentences(String name) throws Exception
  {
    List<String[]> results = new ArrayList<String[]>();
    for (String l : Files.readAllLines(new File(
            System.getenv("TYPING_BENCHMARK_DICTS"), name + ".txt").toPath()))
      results.add(l.replaceAll("^[^\\p{L}\\p{N}']+", "").split("[^\\p{L}\\p{N}']+"));
    return results;
  }

  static String other_than(Map<String, Cdict> dicts, String name)
  {
    for (String n : dicts.keySet())
      if (!n.equals(name))
        return n;
    return null;
  }

  static List<String> context(String[] words, int count)
  {
    return java.util.Arrays.asList(words).subList(
        Math.max(0, count - TypingLanguages.CONTEXT_WORDS), count);
  }

  /** [switched] is when the right language became the current one, starting from
      an other one. [lost] is when the right language was left. */
  void recognition(String languages, Map<String, Cdict> dicts, String name)
      throws Exception
  {
    int[] right = new int[7], clear_wrong = new int[7], total = new int[7];
    int lost = 0, count = 0;
    for (String[] words : sentences(name))
    {
      TypingLanguages l = new TypingLanguages(dicts, other_than(dicts, name));
      TypingLanguages stay = new TypingLanguages(dicts, name);
      boolean was_lost = false;
      for (int i = 0; i <= words.length; i++)
      {
        l.set_context(context(words, i));
        stay.set_context(context(words, i));
        was_lost |= !stay.current().equals(name);
        boolean is_right = l.current().equals(name);
        boolean is_clear = true;
        for (int o : l.others())
          is_clear &= l.is_ruled_out(o);
        for (int slot : new int[] { i, (i == words.length) ? 6 : -1 })
          if (slot >= 0 && (slot < 6 || i == words.length))
          {
            if (slot > 6) continue;
            total[slot]++;
            if (is_right) right[slot]++;
            else if (is_clear) clear_wrong[slot]++;
          }
      }
      count++;
      if (was_lost) lost++;
    }
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < 7; i++)
      b.append(String.format(Locale.ROOT, " %3d (%2d)",
            100 * right[i] / total[i], 100 * clear_wrong[i] / total[i]));
    line("%-22s %-7s |%s | left by mistake in %.1f%% of sentences", languages,
        name, b, 100. * lost / count);
  }

  static int rank(Suggestions s, String word)
  {
    for (int i = 0; i < s.count; i++)
      if (s.suggestions[i].equalsIgnoreCase(word))
        return i;
    return -1;
  }

  /** Type the first half of the words of a sentence, compared to having only
      the right language or only the wrong one. */
  void suggestions(Map<String, Cdict> dicts, String name) throws Exception
  {
    String wrong_name = other_than(dicts, name);
    int[][] shown = new int[4][2];
    int[] total = new int[2];
    int corrupted = 0, corrupted_alone = 0, typed = 0;
    int fixed = 0, fixed_alone = 0, typos = 0;
    long time = 0, time_alone = 0;
    Suggestions alone = TypingBenchmarkTest.new_suggestions(dicts.get(name));
    Suggestions wrong = TypingBenchmarkTest.new_suggestions(dicts.get(wrong_name));
    alone.set_neighbors(TypingBenchmarkTest.neighbors_of(TypingBenchmarkTest.QWERTY));
    for (String[] words : sentences(name))
    {
      TypingLanguages from_right = new TypingLanguages(dicts, name);
      TypingLanguages from_wrong = new TypingLanguages(dicts, wrong_name);
      Suggestions good = TypingBenchmarkTest.new_suggestions(dicts.get(name));
      Suggestions bad = TypingBenchmarkTest.new_suggestions(dicts.get(wrong_name));
      good.set_languages(from_right);
      bad.set_languages(from_wrong);
      good.set_neighbors(TypingBenchmarkTest.neighbors_of(TypingBenchmarkTest.QWERTY));
      for (int i = 0; i < words.length; i++)
      {
        from_right.set_context(context(words, i));
        from_wrong.set_context(context(words, i));
        good._config.current_dictionary = dicts.get(from_right.current());
        bad._config.current_dictionary = dicts.get(from_wrong.current());
        String w = words[i];
        boolean known = w.length() > 3
          && Suggestions.find_typed_word(dicts.get(name), w) != null;
        // Complete words must be kept by the space bar.
        if (known)
        {
          typed++;
          for (Suggestions s : new Suggestions[] { alone, good })
          {
            long t = System.nanoTime();
            s.currently_typed_word(w, false);
            t = System.nanoTime() - t;
            if (s == good) time += t; else time_alone += t;
            if (s.count > 0 && s.can_replace_typed_word()
                && !s.suggestions[0].equalsIgnoreCase(w))
              if (s == good) corrupted++; else corrupted_alone++;
          }
          for (String typo : TypingBenchmarkTest.swaps(w.toLowerCase(Locale.ROOT)))
          {
            if (Suggestions.find_typed_word(dicts.get(name), typo) != null)
              continue;
            typos++;
            for (Suggestions s : new Suggestions[] { alone, good })
            {
              s.currently_typed_word(typo, false);
              if (s.can_replace_typed_word() && rank(s, w) == 0)
                if (s == good) fixed++; else fixed_alone++;
            }
          }
          String prefix = w.substring(0, (w.length() + 1) / 2);
          int place = (i == 0) ? 0 : 1;
          total[place]++;
          Suggestions[] all = { alone, good, bad, wrong };
          for (int j = 0; j < all.length; j++)
          {
            all[j].currently_typed_word(prefix, false);
            if (rank(all[j], w) >= 0) shown[j][place]++;
          }
        }
      }
    }
    for (int place = 0; place < 2; place++)
      line("    %-11s half typed, shown: %2d%% only %s, %2d%% mixed, %2d%% mixed from %s, %2d%% only %s",
          (place == 0) ? "first word" : "other words",
          100 * shown[0][place] / Math.max(1, total[place]), name,
          100 * shown[1][place] / Math.max(1, total[place]),
          100 * shown[2][place] / Math.max(1, total[place]), wrong_name,
          100 * shown[3][place] / Math.max(1, total[place]), wrong_name);
    line("    space bar: corrupts %.2f%% of words (alone %.2f%%), fixes %d%% of swaps (alone %d%%); %d us per word (alone %d)",
        100. * corrupted / typed, 100. * corrupted_alone / typed,
        100 * fixed / typos, 100 * fixed_alone / typos,
        time / typed / 1000, time_alone / typed / 1000);
  }

  void line(String format, Object... args)
  {
    _report.append(String.format(Locale.ROOT, format, args)).append('\n');
  }
}
