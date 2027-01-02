package juloo.keyboard2;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import org.junit.Test;
import static org.junit.Assert.*;

public class EmojiSequenceTest
{
  static int len(String s)
  {
    return EmojiSequence.length_at_end(s);
  }

  @Test
  public void every_emoji_is_removed_at_once() throws Exception
  {
    try (BufferedReader r = new BufferedReader(new InputStreamReader(
            new FileInputStream("res/raw/emojis.txt"), "UTF-8")))
    {
      String e;
      while (!(e = r.readLine()).isEmpty())
      {
        int expected = (e.codePointCount(0, e.length()) > 1) ? e.length() : 0;
        for (String before : new String[]{ "", "a", "1", "a ", "😀", "👍🏿", "🇨🇭", "❤️", e })
          assertEquals(before + e, expected, len(before + e));
      }
    }
  }

  @Test
  public void other_text_is_left_to_the_editor()
  {
    for (String s : new String[]{ "", "a", "1", "é", "e\u0301", "👍", "👍🏿 ",
      "👍🏿a", "क्\u200d", "ക\u200d", "ab\u200d", "\uFE0F", "\u200D", "日本" })
      assertEquals(s, 0, len(s));
  }
}
