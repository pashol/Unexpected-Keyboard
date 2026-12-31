package juloo.keyboard2.stats;

import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import static org.junit.Assert.*;

public class TypingStatsTest
{
  @Test
  public void retyped_characters_are_not_substitutions() throws Exception
  {
    TypingStats stats = stats(file());
    type(stats, "abc");
    backspace(stats, 2);
    type(stats, "bd");

    assertEquals(1, stats.substitution("l", "c", "d").n);
    assertNull(stats.substitution("l", "b", "b"));
  }

  @Test
  public void swapped_missing_and_doubled_characters_are_not_substitutions()
    throws Exception
  {
    // "teh" to "the", "thhe" to "the"
    TypingStats stats = stats(file());
    type(stats, "teh");
    backspace(stats, 2);
    type(stats, "he");
    stats.forget_context();
    type(stats, "thhe");
    backspace(stats, 2);
    type(stats, "e");

    assertTrue(stats.top_substitutions(10).isEmpty());
  }

  @Test
  public void long_deletions_are_rewording() throws Exception
  {
    TypingStats stats = stats(file());
    type(stats, "hello");
    backspace(stats, 5);
    type(stats, "w");

    assertTrue(stats.top_substitutions(10).isEmpty());
    assertEquals(5, stats.total(TypingStats.BACKSPACES));
  }

  @Test
  public void automatic_spaces_are_skipped() throws Exception
  {
    TypingStats stats = stats(file());
    type(stats, ",");
    stats.auto_space();
    backspace(stats, 2);
    type(stats, ".");

    assertEquals(1, stats.substitution("l", ",", ".").n);
  }

  @Test
  public void taps_are_counted_in_a_grid_around_the_center() throws Exception
  {
    TypingStats stats = stats(file());
    stats.tap(touch("a", 0.f, false));
    stats.tap(touch("a", 0.04f, false));
    stats.tap(touch("a", 0.42f, false));
    stats.tap(touch("a", -0.42f, false));

    assertEquals(2, stats.grid_count("l", "a", 0, 0));
    assertEquals(1, stats.grid_count("l", "a", 4, 0));
    assertEquals(1, stats.grid_count("l", "a", -4, 0));
  }

  @Test
  public void statistics_are_saved_loaded_and_deleted() throws Exception
  {
    File file = file();
    TypingStats stats = stats(file);
    stats.tap(touch("a", 0.25f, false));
    stats.tap(touch("a", -0.75f, false));
    stats.typed("1x", touch("a", 0.f, true));
    type(stats, "n");
    backspace(stats, 1);
    type(stats, "m");
    stats.flush();

    TypingStats loaded = stats(file);
    assertEquals(stats.to_json(), loaded.to_json());
    assertEquals(2, loaded.key("l", "a").n);
    assertEquals(-0.5, loaded.key("l", "a").dx, 0.001);
    assertEquals(0.625, loaded.key("l", "a").dx2, 0.001);
    assertEquals(1, loaded.substitution("l", "n", "m").n);
    assertEquals(1, loaded.grid_count("l", "a", 3, 0));

    loaded.clear();
    assertFalse(file.exists());
    assertEquals(0, loaded.total(TypingStats.CHARACTERS));
  }

  @Test
  public void position_of_wrong_taps_is_recorded() throws Exception
  {
    File file = file();
    TypingStats stats = stats(file);
    for (float dx : new float[] { -0.4f, -0.41f, 0.1f })
    {
      stats.typed("m", touch("m", dx, false));
      backspace(stats, 1);
      stats.typed("n", touch("n", 0.3f, false));
    }
    // The position of a swipe means nothing
    stats.typed("m", touch("m", -0.4f, true));
    backspace(stats, 1);
    stats.typed("n", touch("n", 0.f, false));
    stats.flush();

    stats = stats(file);
    assertEquals(4, stats.substitution("l", "m", "n").n);
    assertEquals(2, stats.substitution_grid_count("l", "m", "n", -4, 0));
    assertEquals(1, stats.substitution_grid_count("l", "m", "n", 1, 0));
    assertEquals(0, stats.substitution_grid_count("l", "m", "n", 3, 0));
  }

  @Test
  public void updating_the_app_starts_a_new_period() throws Exception
  {
    File file = file();
    TypingStats stats = new TypingStats(file, 1);
    type(stats, "abc");
    stats.flush();
    stats = new TypingStats(file, 1);
    assertEquals(1, stats.periods_count());
    assertEquals(1, stats.typed_count("l", "a"));

    stats = new TypingStats(file, 2);
    assertEquals(2, stats.periods_count());
    assertEquals(0, stats.typed_count("l", "a"));
    type(stats, "a");
    assertEquals(4, stats.total(TypingStats.CHARACTERS)); // Of all periods
    stats.flush();
    assertEquals(stats.to_json(), new TypingStats(file, 2).to_json());

    stats.clear();
    assertEquals(1, stats.periods_count());
    assertEquals(0, stats.total(TypingStats.CHARACTERS));
  }

  @Test
  public void periods_with_few_characters_are_forgotten_first() throws Exception
  {
    File file = file();
    TypingStats stats = new TypingStats(file, 1);
    type(stats, "abcdef");
    stats.flush();
    for (int i = 2; i < 12; i++)
    {
      stats = new TypingStats(file, i);
      type(stats, "x");
      stats.flush();
    }
    assertEquals(TypingStats.MAX_PERIODS, stats.periods_count());
    assertEquals(6 + TypingStats.MAX_PERIODS - 1, stats.total(TypingStats.CHARACTERS));
  }

  @Test
  public void first_version_of_the_file_becomes_a_period() throws Exception
  {
    File file = file();
    Files.write(file.toPath(), ("{'version':1,'grid_resolution':5,"
          + "'totals':{'characters':7},'typed':{'l':{'m':7}},'deleted':{},"
          + "'swipes':{},'keys':{'l':{'m':{'n':7,'dx':1,'dy':0,'dx2':1,'dy2':0,"
          + "'dxdy':0,'cx':8,'cy':2.5,'width':1,'height':1,'grid':{'2,0':7}}}},"
          + "'substitutions':{'l':{'m>n':[3,1]}}}").replace('\'', '"').getBytes("UTF-8"));
    TypingStats stats = new TypingStats(file, 1);
    assertEquals(2, stats.periods_count());
    assertEquals(7, stats.total(TypingStats.CHARACTERS));
    assertEquals("[m \u2192 n: 3]", stats.top_substitutions(10).toString());
    assertNull(stats.key("l", "m")); // The new period has an other resolution
    type(stats, "a");
    stats.flush();
    org.json.JSONObject old = new org.json.JSONObject(new String(
          Files.readAllBytes(file.toPath()), "UTF-8"))
      .getJSONArray("periods").getJSONObject(0);
    assertEquals(5, old.getInt("grid_resolution"));
    assertEquals(7, old.getJSONObject("keys").getJSONObject("l")
        .getJSONObject("m").getJSONObject("grid").getInt("2,0"));
  }

  @Test(expected = java.io.IOException.class)
  public void corrupted_file_is_not_overwritten() throws Exception
  {
    File file = file();
    Files.write(file.toPath(), "{".getBytes("UTF-8"));
    stats(file);
  }

  static File file() throws Exception
  {
    return new File(Files.createTempDirectory("stats").toFile(), "s.json");
  }

  static TypingStats stats(File file) throws Exception
  {
    return new TypingStats(file);
  }

  static TypingStats.Touch touch(String key, float dx, boolean swipe)
  {
    return new TypingStats.Touch("l", key, dx, 0.f, 0.5f, 0.5f, 1.f, 1.f, swipe);
  }

  static void type(TypingStats stats, String text)
  {
    for (char c : text.toCharArray())
      stats.typed(String.valueOf(c), touch(String.valueOf(c), 0.f, false));
  }

  static void backspace(TypingStats stats, int n)
  {
    for (int i = 0; i < n; i++)
      stats.backspace();
  }
}
