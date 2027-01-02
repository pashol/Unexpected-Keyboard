package juloo.keyboard2;

/** Find the emojis that are made of several code points (skin tones, families,
    flags, etc..). Some apps remove only the last code point on backspace, which
    turns them into an other emoji. */
public final class EmojiSequence
{
  /** Longer than every emojis. */
  public static final int MAX_LENGTH = 64;

  static final int ZWJ = 0x200D;
  static final int KEYCAP = 0x20E3;

  /** Length in chars of the emoji at the end of [text]. Returns [0] if [text]
      doesn't end with an emoji made of several code points. */
  public static int length_at_end(CharSequence text)
  {
    int end = text.length();
    int start = end;
    while (true)
    {
      int i = element_start(text, start);
      if (i < 0)
        break;
      start = i;
      if (start == 0 || Character.codePointBefore(text, start) != ZWJ)
        break;
      // Keep the joiner if it's not preceded by an other emoji.
      if (element_start(text, start - 1) < 0)
        break;
      start--;
    }
    if (start == end || Character.codePointCount(text, start, end) < 2)
      return 0;
    return end - start;
  }

  /** Start of the emoji and its modifiers that ends at [end], not taking
      joiners into account. Returns [-1] if there is none. */
  static int element_start(CharSequence text, int end)
  {
    boolean keycap = false;
    int i = end;
    while (i > 0)
    {
      int c = Character.codePointBefore(text, i);
      i -= Character.charCount(c);
      if (is_regional_indicator(c))
        return flag_start(text, i, end);
      if (c == KEYCAP)
        keycap = true;
      else if (is_skin_tone(c))
      {
        // A skin tone alone is an emoji.
        if (i == 0 || !is_base(Character.codePointBefore(text, i)))
          return i;
      }
      else if (!is_modifier(c))
        return (is_base(c) || (keycap && is_keycap_base(c))) ? i : -1;
    }
    return -1;
  }

  /** Flags are pairs of regional indicators. [i] is the start of the last
      one. */
  static int flag_start(CharSequence text, int i, int end)
  {
    int count = 1;
    int j = i;
    while (j > 0 && is_regional_indicator(Character.codePointBefore(text, j)))
    {
      j -= 2;
      count++;
    }
    return (count % 2 == 0) ? i - 2 : i;
  }

  static boolean is_regional_indicator(int c)
  {
    return c >= 0x1F1E6 && c <= 0x1F1FF;
  }

  static boolean is_skin_tone(int c)
  {
    return c >= 0x1F3FB && c <= 0x1F3FF;
  }

  /** Variation selector and the tags used in flags of regions. */
  static boolean is_modifier(int c)
  {
    return c == 0xFE0F || (c >= 0xE0020 && c <= 0xE007F);
  }

  static boolean is_keycap_base(int c)
  {
    return (c >= '0' && c <= '9') || c == '#' || c == '*';
  }

  static boolean is_base(int c)
  {
    return (c >= 0x1F000 && c <= 0x1FAFF && !is_skin_tone(c)
        && !is_regional_indicator(c))
      || (c >= 0x203C && c <= 0x3299 && c != KEYCAP)
      || c == 0xA9 || c == 0xAE;
  }
}
