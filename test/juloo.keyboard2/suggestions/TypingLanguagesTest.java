package juloo.keyboard2.suggestions;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class TypingLanguagesTest
{
  /** Each language is its name followed by words and their frequency. */
  static TypingLanguages languages(String current, String... languages)
  {
    List<String> names = new ArrayList<String>();
    List<TypingLanguages.Lexicon> lexicons =
      new ArrayList<TypingLanguages.Lexicon>();
    for (String l : languages)
    {
      String[] fields = l.split(" ");
      final Map<String, Integer> words = new HashMap<String, Integer>();
      for (int i = 1; i < fields.length; i += 2)
        words.put(fields[i], Integer.parseInt(fields[i + 1]));
      names.add(fields[0]);
      lexicons.add(new TypingLanguages.Lexicon()
          {
            public int frequency(String word)
            { return words.containsKey(word) ? words.get(word) : -1; }
          });
    }
    return new TypingLanguages(names, lexicons, current);
  }

  static final String A = "a un 14 deux 13 taxi 8 chat 9";
  static final String B = "b one 14 two 13 taxi 8 chat 8";

  static boolean type(TypingLanguages l, String words)
  {
    return l.set_context(Arrays.asList(words.split(" ")));
  }

  @Test
  public void nothing_is_clear_before_typing()
  {
    TypingLanguages l = languages("a", A, B);
    assertEquals("a", l.current());
    assertFalse(l.is_ruled_out(1));
    assertEquals(TypingLanguages.PREFERENCE, l.penalty(1), 0);
  }

  @Test
  public void one_word_confirms_the_language_but_does_not_change_it()
  {
    TypingLanguages l = languages("a", A, B);
    type(l, "un");
    assertTrue(l.is_ruled_out(1));
    assertFalse(type(l, "one"));
    assertEquals("a", l.current());
    // The suggestions from the other language already come first.
    assertFalse(l.is_ruled_out(1));
    assertTrue(l.penalty(1) < 0);
  }

  @Test
  public void several_words_change_the_language()
  {
    TypingLanguages l = languages("a", A, B);
    assertTrue(type(l, "one two"));
    assertEquals("b", l.current());
    assertTrue(l.is_ruled_out(0));
    assertFalse(type(l, "one two one"));
    assertTrue(type(l, "one two one un deux un deux"));
    assertEquals("a", l.current());
  }

  @Test
  public void a_foreign_word_does_not_change_the_language()
  {
    TypingLanguages l = languages("a", A, B);
    assertFalse(type(l, "un deux one"));
    assertEquals("a", l.current());
  }

  @Test
  public void shared_and_unknown_words_say_nothing()
  {
    TypingLanguages l = languages("a", A, B);
    assertFalse(type(l, "taxi chat Zorglub taxi"));
    assertFalse(l.is_ruled_out(1));
  }

  @Test
  public void the_language_is_kept_when_the_text_is_cleared()
  {
    TypingLanguages l = languages("a", A, B);
    type(l, "one two");
    assertFalse(l.set_context(new ArrayList<String>()));
    assertEquals("b", l.current());
    assertFalse(l.is_ruled_out(0));
  }

  @Test
  public void the_choice_of_the_user_has_priority()
  {
    TypingLanguages l = languages("a", A, B);
    type(l, "one two");
    l.choose("a");
    assertFalse(type(l, "one two one two"));
    assertEquals("a", l.current());
    assertTrue(l.is_ruled_out(1));
    assertTrue(l.penalty(1) > 0);
  }

  @Test
  public void three_languages_are_ordered_by_likelihood()
  {
    TypingLanguages l = languages("a", A, B, "c uno 14 dos 13 two 10");
    type(l, "two two");
    assertEquals("b", l.current());
    assertEquals(Arrays.asList(2, 0), l.others());
  }
}
