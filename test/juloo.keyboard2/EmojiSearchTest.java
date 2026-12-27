package juloo.keyboard2;

import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class EmojiSearchTest
{
  static final String NAMES =
    "A\tred heart|love\trotes Herz|Liebe\n"
    + "B\theart suit\tHerz|Kartenspiel\n"
    + "C\tbear face\tBär|Bärengesicht\n"
    + "D\theartbeat\tFüße\n";

  static List<String> search(String query) throws Exception
  {
    return new EmojiSearch(new StringReader(NAMES)).search(query, 10);
  }

  @Test
  public void best_matches_are_first() throws Exception
  {
    assertEquals(Arrays.asList("B", "A"), search("herz"));
    assertEquals(Arrays.asList("A", "B", "D"), search("heart"));
  }

  @Test
  public void case_and_diacritics_are_ignored() throws Exception
  {
    assertEquals(Arrays.asList("C"), search("BAR"));
    assertEquals(Arrays.asList("C"), search("Bär"));
    assertEquals(Arrays.asList("D"), search("fusse"));
  }

  @Test
  public void every_word_must_match_the_beginning_of_a_word() throws Exception
  {
    assertEquals(Arrays.asList("A"), search("he re"));
    assertEquals(Collections.emptyList(), search("heart bear"));
    assertEquals(Collections.emptyList(), search("eart"));
    assertEquals(Collections.emptyList(), search(" "));
  }

  @Test
  public void bundled_names_are_searchable_in_english_and_german() throws Exception
  {
    EmojiSearch s = new EmojiSearch(new InputStreamReader(
          new FileInputStream("res/raw/emoji_names.txt"), "UTF-8"));
    assertTrue(s.search("lachen", 40).contains("😂"));
    assertTrue(s.search("laugh", 40).contains("😂"));
    assertTrue(s.search("schweiz", 40).contains("🇨🇭"));
    assertEquals(3, s.search("a", 3).size());
  }
}
