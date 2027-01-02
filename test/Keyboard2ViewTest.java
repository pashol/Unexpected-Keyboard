package juloo.keyboard2;

import org.junit.Test;
import juloo.keyboard2.suggestions.Suggestions;
import static org.junit.Assert.*;

public class Keyboard2ViewTest
{
  @Test
  public void reset_notifies_handler_of_empty_unshifted_state()
  {
    ResetHandler handler = new ResetHandler();

    Keyboard2View.notify_reset(handler);

    assertEquals(Pointers.Modifiers.EMPTY, handler.mods);
    assertEquals(Pointers.ShiftState.OFF, handler.shift_state);
  }

  @Test
  public void reset_without_handler_is_safe()
  {
    Keyboard2View.notify_reset(null);
  }

  @Test
  public void touch_is_relative_to_the_center_of_the_key()
  {
    KeyboardData.Key a = key("a", 1.f, 0.f);
    KeyboardData.Key b = key("b", 2.f, 0.5f);
    KeyboardData keyboard = keyboard(
        new KeyboardData.Row(java.util.Arrays.asList(a), 1.f, 0.f),
        new KeyboardData.Row(java.util.Arrays.asList(a, b), 1.f, 0.5f));

    // Keys are 100px wide, rows 50px high, margins of 10px and 20px.
    juloo.keyboard2.stats.TypingStats.Touch t = Keyboard2View.touch_of(
        keyboard, b, 270.f, 120.f, 10.f, 20.f, 100.f, 50.f, "l", false);

    assertEquals("b", t.key);
    assertEquals(2.5f, t.cx, 0.001f);
    assertEquals(2.f, t.cy, 0.001f);
    assertEquals(0.1f, t.dx, 0.001f);
    assertEquals(0.f, t.dy, 0.001f);
  }

  @Test
  public void digit_keys_are_not_recorded()
  {
    KeyboardData.Key one = key("1", 1.f, 0.f);
    KeyboardData keyboard = keyboard(
        new KeyboardData.Row(java.util.Arrays.asList(one), 1.f, 0.f));

    assertNull(Keyboard2View.touch_of(keyboard, one, 5.f, 5.f, 0.f, 0.f,
          10.f, 10.f, "l", false));
  }

  static KeyboardData.Key key(String value, float width, float shift)
  {
    KeyValue[] values = new KeyValue[9];
    values[0] = KeyValue.getKeyByName(value);
    return new KeyboardData.Key(values, null, 0, width, shift, null,
        KeyboardData.Key.Role.Normal);
  }

  static KeyboardData keyboard(KeyboardData.Row... rows)
  {
    return new KeyboardData(java.util.Arrays.asList(rows), 10.f, null, null,
        null, null, true, false, true, true);
  }

  static class ResetHandler implements Config.IKeyEventHandler
  {
    public void key_repeated(KeyValue value, Pointers.Modifiers mods) {}
    Pointers.Modifiers mods;
    Pointers.ShiftState shift_state;

    public void key_down(KeyValue value, boolean is_swipe) {}
    public void key_touched(juloo.keyboard2.stats.TypingStats.Touch touch) {}
    public void key_up(KeyValue value, Pointers.Modifiers modifiers) {}
    public void mods_changed(Pointers.Modifiers modifiers,
        Pointers.ShiftState state)
    {
      mods = modifiers;
      shift_state = state;
    }
    public void suggestion_entered(String text) {}
    public void candidate_entered(String text, Suggestions.CandidateType type) {}
    public void personal_candidate_removed(String text) {}
    public String candidate_blocked(String text, Suggestions.CandidateType type) { return null; }
  }
}
