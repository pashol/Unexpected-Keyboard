package juloo.keyboard2.suggestions;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class WordSequencesTest
{
  private final UserDictionaryTest.FakeClock clock = new UserDictionaryTest.FakeClock();
  private static final List<String> NONE = Collections.<String>emptyList();

  private File file() throws Exception
  {
    return new File(Files.createTempDirectory("sequences").toFile(), "sequences.txt");
  }

  @Test
  public void words_typed_often_are_first() throws Exception
  {
    WordSequences s = new WordSequences(file(), clock);
    s.record("guten", "Tag", true);
    s.record("guten", "Morgen", true);
    s.record("Guten", "Morgen", true);
    assertEquals(Arrays.asList("Morgen"), s.followers("GUTEN", true));
    assertEquals(Arrays.asList("Tag"), s.followers("guten", false));
    assertEquals(NONE, s.followers("Morgen", true));
    clock.days(60);
    assertEquals(NONE, s.followers("guten", true));
  }

  @Test
  public void unknown_words_are_learned_the_second_time() throws Exception
  {
    WordSequences s = new WordSequences(file(), clock);
    s.record("en", "guete", false);
    assertEquals(NONE, s.followers("en", false));
    clock.days(31); // Forgotten
    s.record("en", "guete", false);
    assertEquals(NONE, s.followers("en", false));
    s.record("en", "guete", false);
    assertEquals(Arrays.asList("guete"), s.followers("en", true));
  }

  @Test
  public void numbers_and_long_words_are_not_learned() throws Exception
  {
    WordSequences s = new WordSequences(file(), clock);
    for (String w : new String[] { "1234", "a1", "", "'", new String(new char[41]).replace('\0', 'a') })
    {
      s.record("pin", w, true);
      s.record(w, "pin", true);
      assertEquals(NONE, s.followers(w, false));
    }
    assertEquals(NONE, s.followers("pin", false));
    s.record("I", "don't", true);
    assertEquals(Arrays.asList("don't"), s.followers("I", false));
  }

  @Test
  public void is_saved_and_ignores_invalid_lines() throws Exception
  {
    File file = file();
    WordSequences s = new WordSequences(file, clock);
    s.flush();
    assertFalse(file.exists());
    s.record("schönen", "Abend", true);
    s.record("schönen", "Abig", false);
    s.flush();
    Files.write(file.toPath(), "a\tb\n\na\tb\tNaN\tx\n1\t2\t1.0\t1\n".getBytes("UTF-8"),
        java.nio.file.StandardOpenOption.APPEND);
    s = new WordSequences(file, clock);
    assertEquals(Arrays.asList("Abend"), s.followers("schönen", false));
    assertEquals(NONE, s.followers("a", false));
    s.record("schönen", "Abig", false);
    assertEquals(Arrays.asList("Abig"), s.followers("schönen", true));
  }

  @Test
  public void forgets_the_least_used_sequences() throws Exception
  {
    File file = file();
    WordSequences s = new WordSequences(file, clock);
    s.record("often", "used", true);
    s.record("often", "used", true);
    for (int i = 0; i < WordSequences.MAX_SEQUENCES; i++)
    {
      clock.now += 60000;
      s.record("w" + (char)('a' + i % 26), "x" + letters(i), true);
    }
    s.flush();
    int lines = Files.readAllLines(file.toPath()).size();
    assertTrue("" + lines, lines <= WordSequences.MAX_SEQUENCES * 9 / 10
        && lines > WordSequences.MAX_SEQUENCES * 8 / 10);
    s = new WordSequences(file, clock);
    assertEquals(Arrays.asList("used"), s.followers("often", true));
  }

  private static String letters(int i)
  {
    StringBuilder b = new StringBuilder();
    for (int j = 0; j < 4; j++, i /= 26)
      b.append((char)('a' + i % 26));
    return b.toString();
  }
}
