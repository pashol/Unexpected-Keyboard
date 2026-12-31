package juloo.keyboard2.suggestions;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class BlockedWordsTest
{
  private static File new_file() throws Exception
  {
    return new File(Files.createTempDirectory("blocked").toFile(), "blocked_words.txt");
  }

  @Test
  public void blocks_words_per_dictionary_and_case() throws Exception
  {
    BlockedWords b = new BlockedWords(new_file());
    assertTrue(b.set_blocked("gsw_CH", "Das", true));
    assertFalse(b.set_blocked("gsw_CH", "Das", true));
    assertTrue(b.of("gsw_CH").contains("Das"));
    assertFalse(b.of("gsw_CH").contains("das"));
    assertFalse(b.of("de_CH").contains("Das"));
    assertEquals(Collections.emptySet(), b.of(null));
    assertFalse(b.set_blocked(null, "Das", true));
  }

  @Test
  public void words_are_saved_and_can_be_unblocked() throws Exception
  {
    File file = new_file();
    BlockedWords b = new BlockedWords(file);
    b.set_blocked("gsw_CH", "zü", true);
    b.set_blocked("de_CH", "Haus", true);
    b = new BlockedWords(file);
    assertEquals(2, b.all().size());
    assertArrayEquals(new String[] { "de_CH", "Haus" }, b.all().get(0));
    assertTrue(b.set_blocked("gsw_CH", "zü", false));
    b = new BlockedWords(file);
    assertFalse(b.of("gsw_CH").contains("zü"));
    assertTrue(b.of("de_CH").contains("Haus"));
  }

  @Test
  public void words_are_sorted_alphabetically_across_dictionaries() throws Exception
  {
    BlockedWords b = new BlockedWords(new_file());
    for (String w : new String[] { "zü", "Das", "übel", "aber" })
      b.set_blocked("gsw_CH", w, true);
    b.set_blocked("de_CH", "Haus", true);
    StringBuilder words = new StringBuilder();
    for (String[] w : b.sorted())
      words.append(w[1]).append(' ');
    assertEquals("aber Das Haus übel zü ", words.toString());
  }

  @Test
  public void blocked_words_are_not_predicted() throws Exception
  {
    try
    {
      BlockedWords b = new BlockedWords(new_file());
      BlockedWords.set_instance(b);
      juloo.keyboard2.Config config = SuggestionsTest.empty_config();
      config.current_dictionary_name = "gsw_CH";
      Suggestions s = SuggestionsTest.enabled_suggestions(
          SuggestionsTest.engine("Das", "isch"), config);
      assertEquals("Das", s.block_candidate("Das", Suggestions.CandidateType.NEXT_WORD));
      // Not in the dictionary, there is nothing to block.
      assertNull(s.block_candidate("abc", Suggestions.CandidateType.COMPLETION));
      s.currently_typed_word("", false, Collections.singletonList("und"));
      assertArrayEquals(new String[] { "isch", null, null }, s.suggestions);
    }
    finally { BlockedWords.set_instance(null); }
  }
}
