package juloo.keyboard2;

import android.content.ClipData;
import android.content.ClipDescription;
import android.os.PersistableBundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class ClipboardHistoryServiceTest
{
  static ClipDescription description(Boolean sensitive)
  {
    ClipDescription desc = ClipData.newPlainText("label", "text").getDescription();
    if (sensitive != null)
    {
      PersistableBundle extras = new PersistableBundle();
      extras.putBoolean("android.content.extra.IS_SENSITIVE", sensitive);
      desc.setExtras(extras);
    }
    return desc;
  }

  @Test
  public void only_clips_marked_sensitive_are_sensitive()
  {
    assertTrue(ClipboardHistoryService.is_sensitive(description(true)));
    assertFalse(ClipboardHistoryService.is_sensitive(description(false)));
    assertFalse(ClipboardHistoryService.is_sensitive(description(null)));
    assertFalse(ClipboardHistoryService.is_sensitive(null));
  }
}
