package juloo.keyboard2.dict;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;
import juloo.keyboard2.Logs;

/** Remember which language was last typed in each app. Only used when several
    languages are typed at the same time. Not stored in the device protected
    storage nor backed up, as this tells which apps are used. */
public final class AppLanguages
{
  private final File _file;
  private final Properties _languages = new Properties();
  private boolean _modified = false;

  /** Must not be called while the device is locked after a reboot. */
  public static AppLanguages load(Context context)
  {
    return new AppLanguages(file(context));
  }

  public static void delete(Context context)
  {
    file(context).delete();
  }

  private static File file(Context context)
  {
    return new File(context.getNoBackupFilesDir(), "app_languages.properties");
  }

  AppLanguages(File file)
  {
    _file = file;
    if (!file.exists())
      return;
    try (InputStream in = new FileInputStream(file)) { _languages.load(in); }
    catch (IOException | IllegalArgumentException e) { Logs.exn("", e); }
  }

  /** Name of a dictionary or [null]. */
  public synchronized String get(String app, int layout)
  {
    return _languages.getProperty(key(app, layout));
  }

  public synchronized void set(String app, int layout, String dict_name)
  {
    _modified |= !dict_name.equals(
        _languages.setProperty(key(app, layout), dict_name));
  }

  /** Write the changes, if any. */
  public synchronized void flush()
  {
    if (!_modified)
      return;
    try (OutputStream out = new FileOutputStream(_file))
    {
      _languages.store(out, null);
      _modified = false;
    }
    catch (IOException e) { Logs.exn("", e); }
  }

  /** Each layout has its own language, like [Dictionaries.get_selected]. */
  private static String key(String app, int layout)
  {
    return layout + ":" + app;
  }
}
