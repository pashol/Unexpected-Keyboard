package juloo.keyboard2;

import android.view.KeyEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public class AutocapitalisationTest
{
  @Test
  public void enter_and_backspace_refresh_automatic_capitalization()
  {
    assertTrue(Autocapitalisation.should_refresh_caps_mode_after_event(
        KeyEvent.KEYCODE_ENTER));
    assertTrue(Autocapitalisation.should_refresh_caps_mode_after_event(
        KeyEvent.KEYCODE_DEL));
    assertFalse(Autocapitalisation.should_refresh_caps_mode_after_event(
        KeyEvent.KEYCODE_A));
  }
}
