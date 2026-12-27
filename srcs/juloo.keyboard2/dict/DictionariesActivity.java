package juloo.keyboard2.dict;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import juloo.cdict.Cdict;
import juloo.keyboard2.Logs;
import juloo.keyboard2.R;
import juloo.keyboard2.Utils;

public class DictionariesActivity extends Activity
{
  /** Request code of the file picker started by the import button. */
  static final int IMPORT_FILE_REQUEST = 1;

  Dictionaries _dictionaries;
  /** Dictionaries being downloaded. */
  Set<String> _pending = new HashSet<String>();
  DictionaryListView _list_installed;
  DictionaryListView _list_locales;
  DictionaryListView _list_all;

  @Override
  public void onCreate(Bundle savedInstanceState)
  {
    super.onCreate(savedInstanceState);
    _dictionaries = Dictionaries.instance(this);
    setContentView(R.layout.dictionaries_activity);
    _list_installed =
      (DictionaryListView)findViewById(R.id.dictionaries_list_installed);
    _list_locales =
      (DictionaryListView)findViewById(R.id.dictionaries_list_locales);
    _list_all = (DictionaryListView)findViewById(R.id.dictionaries_list_all);
    findViewById(R.id.dictionaries_import_button).setOnClickListener(
        new View.OnClickListener()
        {
          public void onClick(View v) { open_file_picker(); }
        });
    refresh_lists();
  }

  void toggle_installed(String dict_name)
  {
    if (_dictionaries.get_installed().contains(dict_name))
      _dictionaries.uninstall(dict_name);
    else
      download(dict_name);
    refresh_lists();
  }

  void refresh_lists()
  {
    Set<String> installed = _dictionaries.get_installed();
    _list_installed.refresh(installed);
    _list_locales.refresh(installed);
    _list_all.refresh(installed);
  }

  /** Download and install a dictionary, unless it is already in progress. */
  void download(String dict_name)
  {
    if (!_pending.add(dict_name))
      return;
    (new Thread()
     {
       public void run()
       {
         try
         {
           byte[] data = download_dictionary(dict_name);
           runOnUiThread(() -> finish_download(dict_name, data, null));
         }
         catch (Exception e)
         {
           runOnUiThread(() -> finish_download(dict_name, null, e));
         }
       }
     }).start();
  }

  void finish_download(String dict_name, byte[] data, Exception error)
  {
    _pending.remove(dict_name);
    try
    {
      if (error != null)
        throw error;
      _dictionaries.install(dict_name, data);
      post_toast(getString(R.string.dictionaries_download_success));
    }
    catch (Exception e)
    {
      Logs.exn(dict_name, e);
      post_toast(getString(R.string.dictionaries_download_failed)
          + " (" + e.getMessage() + ")");
    }
    refresh_lists();
  }

  /** Must not be called from the main thread. */
  byte[] download_dictionary(String dict_name) throws Exception
  {
    // Remote files are compressed with gzip at rest. Do not use server side
    // compression and force decompression.
    URLConnection con = new URL(url_of_dictionary(dict_name)).openConnection();
    con.setRequestProperty("Accept-Encoding", "identity");
    byte[] data = read_dictionary(con.getInputStream());
    if (!dict_name.equals(known_dictionary_name(data)))
      throw new Exception("Checksum mismatch");
    return data;
  }

  /** Dictionaries are always compressed. */
  static byte[] read_dictionary(InputStream inp) throws Exception
  {
    return Utils.read_all_bytes(new GZIPInputStream(inp));
  }

  /** Identify a dictionary and check that it can be loaded. Unknown files are
      rejected as they can crash libcdict. */
  String known_dictionary_name(byte[] data) throws Exception
  {
    String dict_name =
      SupportedDictionaries.get(getResources()).find_by_checksum(data);
    if (dict_name == null)
      throw new Exception("Unknown dictionary hash");
    Cdict.of_bytes(data);
    return dict_name;
  }

  static final String DICT_REPO_URL =
    "https://raw.githubusercontent.com/Julow/Unexpected-Keyboard-dictionaries/refs/heads/main";

  /** Dictionaries that are only available in this fork, see
      [tools/dictionaries]. */
  static final String FORK_DICT_REPO_URL =
    "https://raw.githubusercontent.com/pashol/Unexpected-Keyboard/refs/heads/master/dictionaries";

  static String url_of_dictionary(String dict_name)
  {
    int format_version = Cdict.format_version();
    String repo = dict_name.equals("gsw_CH") ? FORK_DICT_REPO_URL : DICT_REPO_URL;
    return repo + "/v" + format_version + "/" + dict_name + ".dict";
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data)
  {
    super.onActivityResult(request, result, data);
    if (request == IMPORT_FILE_REQUEST && result == RESULT_OK
        && data != null && data.getData() != null)
      import_file(data.getData());
  }

  /** Accept any file. */
  void open_file_picker()
  {
    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    i.addCategory(Intent.CATEGORY_OPENABLE);
    i.setType("*/*");
    startActivityForResult(i, IMPORT_FILE_REQUEST);
  }

  void import_file(Uri uri)
  {
    (new Thread()
     {
       public void run()
       {
         try
         {
           install_dictionary_from_file(uri);
           post_toast(getString(R.string.dictionaries_import_success));
         }
         catch (Exception e)
         {
           Logs.exn("Dictionary import", e);
           post_toast(getString(R.string.dictionaries_import_failed)
               + " (" + e.getMessage() + ")");
         }
         runOnUiThread(new Runnable()
             {
               public void run() { refresh_lists(); }
             });
       }
     }).start();
  }

  /** Install the dictionary file [uri]. Only accept known dictionaries. */
  void install_dictionary_from_file(Uri uri) throws Exception
  {
    byte[] data = read_dictionary(getContentResolver().openInputStream(uri));
    _dictionaries.install(known_dictionary_name(data), data);
  }

  /** Show a message to the user. Can be called from any thread. */
  void post_toast(String msg)
  {
    runOnUiThread(new Runnable()
        {
          public void run()
          {
            Toast.makeText(DictionariesActivity.this, msg,
                Toast.LENGTH_SHORT).show();
          }
        });
  }
}
