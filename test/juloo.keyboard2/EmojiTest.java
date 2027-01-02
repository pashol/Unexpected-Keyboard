package juloo.keyboard2;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

public class EmojiTest
{
  @BeforeClass
  public static void load() throws Exception
  {
    if (Emoji.getNumGroups() == 0)
      Emoji.load(new BufferedReader(new InputStreamReader(
              new FileInputStream("res/raw/emojis.txt"), "UTF-8")));
  }

  static String variants(String base)
  {
    return Emoji.getEmojiByString(base).variants().toString();
  }

  @Test
  public void groups_contain_no_skin_tones()
  {
    assertEquals(9, Emoji.getNumGroups());
    for (int g = 0; g < Emoji.getNumGroups(); g++)
      for (Emoji e : Emoji.getEmojisByGroup(g))
        for (int tone = 0x1F3FB; tone <= 0x1F3FF; tone++)
          assertFalse(e.toString(), e.toString().contains(
                new String(Character.toChars(tone))));
  }

  @Test
  public void every_emoji_is_reachable() throws Exception
  {
    Set<String> reachable = new HashSet<String>();
    for (int g = 0; g < Emoji.getNumGroups(); g++)
      for (Emoji e : Emoji.getEmojisByGroup(g))
      {
        int n = e.variants().size();
        assertTrue(e + " " + n, n == 0 || n == 5 || n == 25);
        reachable.add(e.toString());
        for (Emoji v : e.variants())
        {
          assertSame(e, v.base());
          reachable.add(v.toString());
        }
      }
    try (BufferedReader r = new BufferedReader(new InputStreamReader(
            new FileInputStream("res/raw/emojis.txt"), "UTF-8")))
    {
      String line;
      while (!(line = r.readLine()).isEmpty())
        assertTrue(line, reachable.contains(line));
    }
  }

  @Test
  public void variants_are_sorted_by_skin_tone()
  {
    assertEquals("[👍🏻, 👍🏼, 👍🏽, 👍🏾, 👍🏿]", variants("👍"));
    // The variation selector is replaced by the skin tone.
    assertEquals("[☝🏻, ☝🏼, ☝🏽, ☝🏾, ☝🏿]", variants("☝️"));
    assertEquals("[]", variants("😀"));
    // One row for each skin tone of the first person.
    List<Emoji> handshake = Emoji.getEmojiByString("🤝").variants();
    assertEquals("🤝🏻", handshake.get(0).toString());
    assertEquals("🫱🏻‍🫲🏼", handshake.get(1).toString());
    assertEquals("🤝🏼", handshake.get(6).toString());
    assertEquals("🤝🏿", handshake.get(24).toString());
  }
}
