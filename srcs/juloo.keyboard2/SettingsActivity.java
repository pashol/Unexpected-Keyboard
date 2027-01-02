package juloo.keyboard2;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceManager;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import juloo.keyboard2.dict.DictionariesActivity;
import juloo.keyboard2.prefs.TypingLanguagesPreference;
import juloo.keyboard2.stats.TypingStats;
import juloo.keyboard2.suggestions.BlockedWordsActivity;
import juloo.keyboard2.suggestions.UserDictionary;

public class SettingsActivity extends PreferenceActivity
{
  private static final int EXPORT_USER_DICTIONARY = 1;
  private static final int IMPORT_USER_DICTIONARY = 2;
  private static final int EXPORT_TYPING_STATISTICS = 3;
  private final ExecutorService _dictionary_executor = Executors.newSingleThreadExecutor();

  @Override
  public void onCreate(Bundle savedInstanceState)
  {
    super.onCreate(savedInstanceState);
    // The preferences can't be read when in direct-boot mode. Avoid crashing
    // and don't allow changing the settings.
    // Run the config migration on this prefs as it might be different from the
    // one used by the keyboard, which have been migrated.
    try
    {
      Config.migrate(getPreferenceManager().getSharedPreferences());
    }
    catch (Exception _e) { fallbackEncrypted(); return; }
    addPreferencesFromResource(R.xml.settings);
    UserDictionary.init(this);
    findPreference("dictionaries").setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener()
        {
          @Override public boolean onPreferenceClick(Preference preference)
          {
            startActivity(new Intent(SettingsActivity.this, DictionariesActivity.class));
            return true;
          }
        });
    findPreference("blocked_words").setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener()
        {
          @Override public boolean onPreferenceClick(Preference preference)
          {
            startActivity(new Intent(SettingsActivity.this, BlockedWordsActivity.class));
            return true;
          }
        });
    setup_typing_statistics();
    setup_about();

    boolean foldableDevice = FoldStateTracker.isFoldableDevice(this);
    findPreference("margin_bottom_portrait_unfolded").setEnabled(foldableDevice);
    findPreference("margin_bottom_landscape_unfolded").setEnabled(foldableDevice);
    findPreference("horizontal_margin_portrait_unfolded").setEnabled(foldableDevice);
    findPreference("horizontal_margin_landscape_unfolded").setEnabled(foldableDevice);
    findPreference("keyboard_height_unfolded").setEnabled(foldableDevice);
    findPreference("keyboard_height_landscape_unfolded").setEnabled(foldableDevice);
    findPreference("user_dictionary_export").setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener()
        {
          @Override public boolean onPreferenceClick(Preference preference)
          {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TITLE, "user_dictionary.txt");
            startActivityForResult(intent, EXPORT_USER_DICTIONARY);
            return true;
          }
        });
    findPreference("user_dictionary_import").setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener()
        {
          @Override public boolean onPreferenceClick(Preference preference)
          {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("text/plain");
            startActivityForResult(intent, IMPORT_USER_DICTIONARY);
            return true;
          }
        });
  }

  private void setup_about()
  {
    try
    {
      PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
      findPreference("about_version").setSummary(getString(
            R.string.pref_about_version_updated, info.versionName,
            info.versionCode, DateFormat.getDateTimeInstance(DateFormat.MEDIUM,
              DateFormat.SHORT).format(new Date(info.lastUpdateTime))));
    }
    catch (PackageManager.NameNotFoundException _e) {}
    setup_link("about_author", R.string.about_author_url);
    setup_link("about_source", R.string.about_source_url);
    setup_link("about_donate", R.string.about_donate_url);
    setup_link("about_original", R.string.about_original_url);
    findPreference("about_licenses").setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener()
        {
          @Override public boolean onPreferenceClick(Preference preference)
          {
            new AlertDialog.Builder(SettingsActivity.this)
              .setTitle(R.string.pref_about_licenses)
              .setMessage(getString(R.string.pref_about_licenses_summary)
                  + "\n\nNoto Emoji\n\n" + read_asset("noto_emoji_3d_LICENSE.txt")
                  + "\n\nAOSP LatinIME\n\n" + read_asset("latinime/NOTICE"))
              .setPositiveButton(android.R.string.ok, null)
              .show();
            return true;
          }
        });
  }

  private void setup_link(String key, final int url)
  {
    findPreference(key).setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener()
        {
          @Override public boolean onPreferenceClick(Preference preference)
          {
            try
            {
              startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(url))));
            }
            catch (ActivityNotFoundException _e) {} // No browser
            return true;
          }
        });
  }

  private String read_asset(String name)
  {
    try (InputStream in = getAssets().open(name))
    {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[4096];
      int n;
      while ((n = in.read(buffer)) > 0)
        out.write(buffer, 0, n);
      return out.toString("UTF-8");
    }
    catch (IOException e)
    {
      Logs.exn("Failed to read " + name, e);
      return "";
    }
  }

  private void setup_typing_statistics()
  {
    findPreference("typing_statistics_show").setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener()
        {
          @Override public boolean onPreferenceClick(Preference preference)
          {
            run_in_background(_dictionary_executor,
                () -> show_typing_statistics(TypingStats.load(SettingsActivity.this)));
            return true;
          }
        });
    findPreference("typing_statistics_export").setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener()
        {
          @Override public boolean onPreferenceClick(Preference preference)
          {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "typing_statistics.json");
            startActivityForResult(intent, EXPORT_TYPING_STATISTICS);
            return true;
          }
        });
    findPreference("typing_statistics_delete").setOnPreferenceClickListener(
        new Preference.OnPreferenceClickListener()
        {
          @Override public boolean onPreferenceClick(Preference preference)
          {
            new AlertDialog.Builder(SettingsActivity.this)
              .setTitle(R.string.pref_typing_statistics_delete)
              .setNegativeButton(android.R.string.cancel, null)
              .setPositiveButton(android.R.string.ok, (dialog, which) ->
                  run_in_background(_dictionary_executor, () -> {
                    TypingStats stats = TypingStats.load(SettingsActivity.this);
                    if (stats == null)
                      show_toast(R.string.typing_statistics_failed);
                    else
                      stats.clear();
                  }))
              .show();
            return true;
          }
        });
  }

  private void show_typing_statistics(TypingStats stats)
  {
    if (stats == null)
    {
      show_toast(R.string.typing_statistics_failed);
      return;
    }
    int characters = stats.total(TypingStats.CHARACTERS);
    int backspaces = stats.total(TypingStats.BACKSPACES);
    StringBuilder message = new StringBuilder(getString(
          R.string.typing_statistics_summary, characters, backspaces,
          100. * backspaces / Math.max(characters, 1),
          stats.total(TypingStats.DELETED_WORDS),
          stats.total(TypingStats.SUGGESTIONS_PICKED),
          stats.total(TypingStats.AUTOCORRECTIONS),
          stats.total(TypingStats.AUTOCORRECTIONS_UNDONE)));
    List<String> substitutions = stats.top_substitutions(10);
    if (!substitutions.isEmpty())
    {
      message.append("\n\n")
        .append(getString(R.string.typing_statistics_substitutions));
      for (String s : substitutions)
        message.append('\n').append(s);
    }
    runOnUiThread(() ->
      {
        if (can_update_ui())
          new AlertDialog.Builder(this)
            .setTitle(R.string.pref_typing_statistics_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show();
      });
  }

  private void export_typing_statistics(Uri uri)
  {
    run_in_background(_dictionary_executor, () -> {
      TypingStats stats = TypingStats.load(this);
      int message = R.string.typing_statistics_failed;
      if (stats != null)
      {
        try (OutputStream stream = getContentResolver().openOutputStream(uri, "wt"))
        {
          if (stream != null)
          {
            TypingStats.write(stream, stats.to_json());
            message = R.string.typing_statistics_export_success;
          }
        }
        catch (IOException | SecurityException e) {}
      }
      show_toast(message);
    });
  }

  private void show_toast(int message)
  {
    runOnUiThread(() ->
      {
        if (can_update_ui())
          Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
      });
  }

  @Override
  protected void onActivityResult(int request_code, int result_code, Intent data)
  {
    super.onActivityResult(request_code, result_code, data);
    if (result_code != RESULT_OK || data == null || data.getData() == null)
      return;
    Uri uri = data.getData();
    if (request_code == EXPORT_USER_DICTIONARY)
      export_user_dictionary(uri);
    else if (request_code == EXPORT_TYPING_STATISTICS)
      export_typing_statistics(uri);
    else if (request_code == IMPORT_USER_DICTIONARY)
    {
      new AlertDialog.Builder(this)
        .setTitle(R.string.user_dictionary_import_title)
        .setNegativeButton(R.string.user_dictionary_import_merge,
            (dialog, which) -> import_user_dictionary(uri, false))
        .setPositiveButton(R.string.user_dictionary_import_replace,
            (dialog, which) -> import_user_dictionary(uri, true))
        .show();
    }
  }

  private void import_user_dictionary(Uri uri, boolean replace)
  {
    run_in_background(_dictionary_executor, () ->
        show_import_result(UserDictionary.instance().importFrom(
            getContentResolver(), uri, replace)));
  }

  private void export_user_dictionary(Uri uri)
  {
    run_in_background(_dictionary_executor, () ->
        show_export_result(UserDictionary.instance().exportTo(getContentResolver(), uri)));
  }

  private void show_export_result(int count)
  {
    runOnUiThread(() ->
      {
        if (can_update_ui())
          Toast.makeText(this, count < 0 ? R.string.user_dictionary_export_failed
              : R.string.user_dictionary_export_success, Toast.LENGTH_SHORT).show();
      });
  }

  private void show_import_result(int count)
  {
    runOnUiThread(() ->
      {
        if (!can_update_ui())
          return;
        int message = import_result_message(count);
        CharSequence message_text = count > 0 ? getString(message, count) : getString(message);
        Toast.makeText(this, message_text,
            Toast.LENGTH_SHORT).show();
      });
  }

  private boolean can_update_ui()
  {
    return !isFinishing() && (Build.VERSION.SDK_INT < 17 || !isDestroyed());
  }

  static void run_in_background(Executor executor, Runnable work)
  {
    executor.execute(work);
  }

  static int import_result_message(int count)
  {
    if (count < 0)
      return R.string.user_dictionary_import_failed;
    if (count == 0)
      return R.string.user_dictionary_import_no_new_words;
    return R.string.user_dictionary_import_success;
  }

  void fallbackEncrypted()
  {
    // Can't communicate with the user here.
    finish();
  }

  @Override
  protected void onResume()
  {
    super.onResume();
    TypingLanguagesPreference languages =
      (TypingLanguagesPreference)findPreference(TypingLanguagesPreference.KEY);
    if (languages != null) // The settings are not shown in direct-boot mode
      languages.refresh_entries();
  }

  protected void onStop()
  {
    DirectBootAwarePreferences
      .copy_preferences_to_protected_storage(this,
          getPreferenceManager().getSharedPreferences());
    super.onStop();
  }

  @Override
  protected void onDestroy()
  {
    _dictionary_executor.shutdown();
    super.onDestroy();
  }
}
