package juloo.keyboard2.suggestions;

import java.util.HashMap;
import java.util.Map;
import juloo.keyboard2.KeyValue;
import juloo.keyboard2.KeyboardData;

/** Tells which characters are next to each other on the keyboard. Typing a
    neighbor of the intended key is the most common typing mistake. */
public final class KeyNeighbors
{
  /** Square of the largest distance between the centers of two neighbors, in key
      width and row height. Includes the keys that are half a key further on the
      next row but not the ones in diagonal. */
  static final float MAX_DISTANCE_2 = 1.5f;

  private final Map<Character, float[]> _positions = new HashMap<Character, float[]>();

  KeyNeighbors() {}

  /** Only the characters that are typed without a swipe are considered. */
  public static KeyNeighbors of_keyboard(KeyboardData keyboard)
  {
    KeyNeighbors n = new KeyNeighbors();
    float y = 0.f;
    for (KeyboardData.Row row : keyboard.rows)
    {
      y += row.shift;
      float x = 0.f;
      for (KeyboardData.Key key : row.keys)
      {
        x += key.shift;
        KeyValue k = key.keys[0];
        if (k != null && k.getKind() == KeyValue.Kind.Char)
          n.add(k.getChar(), x + key.width / 2, y + row.height / 2);
        x += key.width;
      }
      y += row.height;
    }
    return n;
  }

  void add(char c, float x, float y)
  {
    _positions.put(Character.toLowerCase(c), new float[] { x, y });
  }

  /** Whether [a] and [b] are on two keys that are next to each other. */
  public boolean are_neighbors(char a, char b)
  {
    float[] pa = _positions.get(Character.toLowerCase(a));
    float[] pb = _positions.get(Character.toLowerCase(b));
    if (pa == null || pb == null || pa == pb)
      return false;
    float dx = pa[0] - pb[0], dy = pa[1] - pb[1];
    return dx * dx + dy * dy <= MAX_DISTANCE_2;
  }

  /** Whether [typed] becomes [word] by replacing one letter by a neighbor.
      Differences of case and diacritics are ignored. */
  boolean is_neighbor_typo(String typed, String word)
  {
    if (typed.length() != word.length())
      return false;
    String folded_typed = Suggestions.apply_substitutions(typed);
    String folded_word = Suggestions.apply_substitutions(word);
    int diff = -1;
    for (int i = 0; i < typed.length(); i++)
      if (Character.toLowerCase(folded_typed.charAt(i))
          != Character.toLowerCase(folded_word.charAt(i)))
      {
        if (diff >= 0)
          return false;
        diff = i;
      }
    // Letters with diacritics have their own key on some layouts.
    return diff >= 0
      && (are_neighbors(typed.charAt(diff), word.charAt(diff))
          || are_neighbors(typed.charAt(diff), folded_word.charAt(diff)));
  }
}
