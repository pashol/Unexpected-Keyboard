package juloo.keyboard2.dict;

import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import static org.junit.Assert.*;

public class AppLanguagesTest
{
  @Test
  public void languages_are_saved_for_each_app_and_layout() throws Exception
  {
    File file = new File(Files.createTempDirectory("apps").toFile(), "languages");
    AppLanguages l = new AppLanguages(file);
    l.flush();
    assertFalse(file.exists());
    l.set("com.example", 0, "fr");
    l.set("com.example", 1, "el");
    l.set("com.example", 0, "de_CH");
    l.flush();
    l = new AppLanguages(file);
    assertEquals("de_CH", l.get("com.example", 0));
    assertEquals("el", l.get("com.example", 1));
    assertNull(l.get("com.other", 0));
  }
}
