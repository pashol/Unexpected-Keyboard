package juloo.keyboard2;

import java.util.Arrays;
import juloo.keyboard2.suggestions.KeyNeighbors;
import org.junit.Test;
import static org.junit.Assert.*;

public class KeyNeighborsOfKeyboardTest
{
  static KeyboardData.Key key(char c, float width, float shift)
  {
    KeyValue[] values = new KeyValue[9];
    values[0] = KeyValue.getKeyByName(String.valueOf(c));
    return new KeyboardData.Key(values, null, 0, width, shift, null,
        KeyboardData.Key.Role.Normal);
  }

  @Test
  public void uses_the_shift_and_the_size_of_the_keys()
  {
    // Centers: a 0.5, b 1.5, c 3.5 on the first row, d 1.5 on the second.
    KeyNeighbors n = KeyNeighbors.of_keyboard(new KeyboardData(Arrays.asList(
            new KeyboardData.Row(Arrays.asList(key('a', 1.f, 0.f),
                key('b', 1.f, 0.f), key('c', 1.f, 1.f)), 1.f, 0.f),
            new KeyboardData.Row(Arrays.asList(key('d', 2.f, 0.5f)), 1.f, 0.f)),
          10.f, null, null, null, null, true, false, true, true));
    assertTrue(n.are_neighbors('a', 'b'));
    assertTrue(n.are_neighbors('b', 'd'));
    assertFalse(n.are_neighbors('b', 'c'));
    assertFalse(n.are_neighbors('a', 'd'));
  }
}
