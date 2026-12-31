package juloo.keyboard2.suggestions;

import java.io.File;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class UserDictionaryTest
{
  private UserDictionary dictionary() throws Exception
  {
    File directory = Files.createTempDirectory("user-dictionary").toFile();
    return new UserDictionary(new File(directory, "user_words.txt"));
  }

  private int import_stream(UserDictionary dictionary, byte[] input, boolean replace)
      throws Exception
  {
    Method method = UserDictionary.class.getDeclaredMethod("import_stream",
        java.io.InputStream.class, boolean.class);
    method.setAccessible(true);
    return ((Integer)method.invoke(dictionary, new ByteArrayInputStream(input), replace)).intValue();
  }

  @Test
  public void contains_exactly_compares_the_case() throws Exception
  {
    UserDictionary d = new UserDictionary(new File(
          java.nio.file.Files.createTempDirectory("dictionary").toFile(), "user_words.txt"));
    d.record_use("das", false); // Pending
    assertFalse(d.contains_exactly("das"));
    d.record_use("das", false);
    assertTrue(d.contains_exactly("das"));
    assertFalse(d.contains_exactly("Das"));
  }

  @Test
  public void persists_entered_casing_and_matches_case_insensitively() throws Exception
  {
    UserDictionary dictionary = dictionary();
    assertTrue(dictionary.add("iPhone"));
    assertTrue(dictionary.contains("IPHONE"));
    assertArrayEquals(new String[] { "iPhone" }, dictionary.find_prefix("iph", 2));

    UserDictionary reloaded = new UserDictionary(dictionary.file());
    assertTrue(reloaded.contains("iphone"));
    assertArrayEquals(new String[] { "iPhone" }, reloaded.find_prefix("iph", 2));
    assertTrue(reloaded.remove("IPHONE"));
    assertFalse(reloaded.contains("iPhone"));
  }

  @Test
  public void finds_exact_word_before_prefixes() throws Exception
  {
    UserDictionary dictionary = dictionary();
    dictionary.add("Erd");
    dictionary.add("Erde");
    dictionary.add("Erden");

    assertArrayEquals(new String[] { "Erd", "Erde", "Erden" },
        dictionary.find_prefix("erd", 3));
  }

  @Test
  public void imports_merge_and_replace_valid_lines() throws Exception
  {
    UserDictionary dictionary = dictionary();
    dictionary.add("Kept");

    assertEquals(1, dictionary.import_lines(Arrays.asList(" Added ", "no", "", "KEPT"), false));
    assertArrayEquals(new String[] { "Added", "Kept" }, dictionary.find_prefix("", 3));

    assertEquals(1, dictionary.import_lines(Arrays.asList("Fresh", "x"), true));
    assertArrayEquals(new String[] { "Fresh" }, dictionary.find_prefix("", 3));
  }

  @Test
  public void ignores_invalid_local_file_content() throws Exception
  {
    UserDictionary dictionary = dictionary();
    Files.write(dictionary.file().toPath(), "ok\nFine\n  Valid  \n".getBytes(StandardCharsets.UTF_8));

    UserDictionary reloaded = new UserDictionary(dictionary.file());
    assertFalse(reloaded.contains("ok"));
    assertTrue(reloaded.contains("fine"));
    assertTrue(reloaded.contains("valid"));
  }

  @Test
  public void keeps_words_when_replace_import_has_invalid_utf8() throws Exception
  {
    UserDictionary dictionary = dictionary();
    dictionary.add("Existing");

    assertEquals(-1, import_stream(dictionary,
        new byte[] { 'N', 'e', 'w', (byte)0xc3, 0x28 }, true));
    assertArrayEquals(new String[] { "Existing" }, dictionary.find_prefix("", 2));
  }

  @Test
  public void keeps_words_when_replace_persistence_fails() throws Exception
  {
    UserDictionary dictionary = dictionary();
    dictionary.add("Existing");
    assertTrue(dictionary.file().setWritable(false, false));
    assertTrue(dictionary.file().getParentFile().setWritable(false, false));
    try
    {
      assertEquals(-1, dictionary.import_lines(Arrays.asList("Replacement"), true));
      assertArrayEquals(new String[] { "Existing" }, dictionary.find_prefix("", 2));
    }
    finally
    {
      dictionary.file().getParentFile().setWritable(true, false);
      dictionary.file().setWritable(true, false);
    }
  }

  @Test
  public void add_keeps_existing_words_when_persistence_fails() throws Exception
  {
    UserDictionary dictionary = dictionary();
    dictionary.add("Existing");
    assertTrue(dictionary.file().getParentFile().setWritable(false, false));
    try
    {
      assertFalse(dictionary.add("Added"));
      assertArrayEquals(new String[] { "Existing" }, dictionary.find_prefix("", 2));
    }
    finally
    {
      dictionary.file().getParentFile().setWritable(true, false);
    }
  }

  @Test
  public void remove_keeps_existing_words_when_persistence_fails() throws Exception
  {
    UserDictionary dictionary = dictionary();
    dictionary.add("Existing");
    assertTrue(dictionary.file().getParentFile().setWritable(false, false));
    try
    {
      assertFalse(dictionary.remove("Existing"));
      assertArrayEquals(new String[] { "Existing" }, dictionary.find_prefix("", 2));
    }
    finally
    {
      dictionary.file().getParentFile().setWritable(true, false);
    }
  }

  @Test
  public void snapshots_remain_stable_after_later_mutations() throws Exception
  {
    UserDictionary dictionary = dictionary();
    dictionary.add("Existing");
    String[] snapshot = dictionary.snapshot_words();

    dictionary.add("Later");

    assertArrayEquals(new String[] { "Existing" }, snapshot);
    assertArrayEquals(new String[] { "Existing", "Later" }, dictionary.snapshot_words());
  }

  @Test
  public void file_unreadable_at_startup_is_not_overwritten() throws Exception
  {
    java.io.File dir = java.nio.file.Files.createTempDirectory("boot").toFile();
    java.io.File file = new java.io.File(dir, "user_words.txt");
    UserDictionary dictionary = new UserDictionary(file);
    java.nio.file.Files.write(file.toPath(), "Alpha\n".getBytes("UTF-8"));
    assertTrue(dictionary.add("Gamma"));
    assertArrayEquals(new String[] { "Alpha", "Gamma" },
        new UserDictionary(file).snapshot_words());
  }

  static class FakeClock implements UserDictionary.Clock
  {
    static final long DAY = 24L * 3600 * 1000;
    long now = 20000 * DAY;
    public long now() { return now; }
    void days(int n) { now += n * DAY; }
  }

  private final FakeClock clock = new FakeClock();

  private UserDictionary clocked_dictionary() throws Exception
  {
    File directory = Files.createTempDirectory("user-dictionary").toFile();
    return new UserDictionary(new File(directory, "user_words.txt"), clock);
  }

  private UserDictionary reload(UserDictionary dictionary)
  {
    return new UserDictionary(dictionary.file(), clock);
  }

  @Test
  public void word_is_learned_the_second_time() throws Exception
  {
    UserDictionary dictionary = clocked_dictionary();
    assertFalse(dictionary.record_use("Znüni", false));
    assertFalse(dictionary.contains("Znüni"));
    assertEquals(0, dictionary.find_prefix("znü", 2).length);
    assertEquals(0, dictionary.snapshot_words().length);
    assertTrue(dictionary.record_use("Znüni", false));
    assertTrue(dictionary.contains("Znüni"));
    assertTrue(reload(dictionary).contains("Znüni"));
  }

  @Test
  public void confirmed_word_is_learned_immediately() throws Exception
  {
    UserDictionary dictionary = clocked_dictionary();
    assertTrue(dictionary.record_use("Znüni", true));
    assertTrue(reload(dictionary).contains("Znüni"));
    assertFalse(dictionary.record_use("no", true));
  }

  @Test
  public void pending_words_survive_a_restart_but_expire() throws Exception
  {
    UserDictionary dictionary = clocked_dictionary();
    dictionary.record_use("Znüni", false);
    dictionary.flush();
    dictionary = reload(dictionary);
    assertFalse(dictionary.contains("Znüni"));
    clock.days(29);
    assertTrue(dictionary.record_use("Znüni", false));

    dictionary.record_use("Tippfeler", false);
    clock.days(31);
    assertFalse(dictionary.record_use("Tippfeler", false));
    assertTrue(dictionary.contains("Znüni"));
  }

  @Test
  public void pending_words_are_limited_to_the_most_recent() throws Exception
  {
    UserDictionary dictionary = clocked_dictionary();
    for (int i = 0; i <= UserDictionary.MAX_PENDING; i++)
    {
      dictionary.record_use("word" + i, false);
      clock.now++;
    }
    assertTrue(dictionary.record_use("word" + UserDictionary.MAX_PENDING, false));
    assertFalse(dictionary.record_use("word0", false));
  }

  @Test
  public void ranks_by_use_then_decays() throws Exception
  {
    UserDictionary dictionary = clocked_dictionary();
    dictionary.add("Annabelle");
    dictionary.add("Anna");
    dictionary.add("Annika");
    for (int i = 0; i < 4; i++)
      dictionary.record_use("Annika", false);
    dictionary.record_use("Annabelle", false);
    assertArrayEquals(new String[] { "Annika", "Annabelle", "Anna" },
        dictionary.find_prefix("ann", 3));
    dictionary.flush();
    dictionary = reload(dictionary);
    assertArrayEquals(new String[] { "Annika", "Annabelle", "Anna" },
        dictionary.find_prefix("ann", 3));
    // Equal words still come first.
    assertEquals("Anna", dictionary.find_prefix("anna", 3)[0]);
    clock.days(365);
    dictionary.record_use("Anna", false);
    assertEquals("Anna", dictionary.find_prefix("ann", 1)[0]);
  }

  @Test
  public void adding_or_importing_a_pending_word_confirms_it() throws Exception
  {
    UserDictionary dictionary = clocked_dictionary();
    dictionary.record_use("Znacht", false);
    dictionary.record_use("Zvieri", false);
    assertTrue(dictionary.add("Znacht"));
    assertEquals(1, dictionary.import_lines(Arrays.asList("Zvieri"), false));
    assertArrayEquals(new String[] { "Znacht", "Zvieri" }, dictionary.snapshot_words());
  }

  @Test
  public void reads_files_with_and_without_usage() throws Exception
  {
    UserDictionary dictionary = clocked_dictionary();
    Files.write(dictionary.file().toPath(), ("Alt\nNeu\t2.5\t" + clock.now
          + "\nOffen\t?\t" + clock.now + "\nKaputt\tNaN\tx\n").getBytes("UTF-8"));
    dictionary = reload(dictionary);
    assertArrayEquals(new String[] { "Alt", "Kaputt", "Neu" }, dictionary.snapshot_words());
    assertEquals("Neu", dictionary.find_prefix("", 1)[0]);
    assertTrue(dictionary.record_use("Offen", false));
  }

  @Test
  public void unused_words_keep_the_original_file_format() throws Exception
  {
    UserDictionary dictionary = clocked_dictionary();
    dictionary.add("Beta");
    dictionary.add("Alpha");
    assertEquals("Alpha\nBeta\n",
        new String(Files.readAllBytes(dictionary.file().toPath()), "UTF-8"));
  }

  @Test
  public void failed_flush_is_tried_again() throws Exception
  {
    UserDictionary dictionary = clocked_dictionary();
    dictionary.add("Annabelle");
    dictionary.add("Annika");
    dictionary.record_use("Annika", false);
    File parent = dictionary.file().getParentFile();
    assertTrue(parent.setWritable(false, false));
    try { dictionary.flush(); }
    finally { parent.setWritable(true, false); }
    assertEquals("Annabelle", reload(dictionary).find_prefix("ann", 1)[0]);
    dictionary.flush();
    assertEquals("Annika", reload(dictionary).find_prefix("ann", 1)[0]);
  }
}
