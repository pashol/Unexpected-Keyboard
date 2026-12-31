package juloo.keyboard2;

import android.text.InputType;
import org.junit.Test;
import static org.junit.Assert.*;

public class EditorConfigTest
{
  @Test
  public void punctuation_auto_spacing_is_disabled_for_ineligible_editors()
  {
    assertTrue(EditorConfig.no_auto_space_after_punct_for_input_type(
        InputType.TYPE_CLASS_NUMBER));
    assertTrue(EditorConfig.no_auto_space_after_punct_for_input_type(
        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));
    assertTrue(EditorConfig.no_auto_space_after_punct_for_input_type(
        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD));
    assertTrue(EditorConfig.no_auto_space_after_punct_for_input_type(
        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD));
    assertTrue(EditorConfig.no_auto_space_after_punct_for_input_type(
        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI));
    assertTrue(EditorConfig.no_auto_space_after_punct_for_input_type(
        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS));
    assertTrue(EditorConfig.no_auto_space_after_punct_for_input_type(
        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS));
  }

  @Test
  public void punctuation_auto_spacing_is_enabled_for_plain_text()
  {
    assertFalse(EditorConfig.no_auto_space_after_punct_for_input_type(
        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_NORMAL));
  }

  @Test
  public void statistics_are_not_allowed_by_default()
  {
    assertFalse(new EditorConfig().allow_statistics);
  }

  @Test
  public void learning_is_denied_in_private_editors()
  {
    int text = android.text.InputType.TYPE_CLASS_TEXT;
    assertTrue(EditorConfig.allow_learning_for_editor(text, 0));
    assertFalse(EditorConfig.allow_learning_for_editor(text, android.view
          .inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING));
    int[] denied = {
      android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,
      android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
      android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
      android.text.InputType.TYPE_TEXT_VARIATION_URI,
      android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
      android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
    };
    for (int d : denied)
      assertFalse(EditorConfig.allow_learning_for_editor(text | d, 0));
  }
}
