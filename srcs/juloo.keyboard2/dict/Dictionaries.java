package juloo.keyboard2.dict;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import juloo.cdict.Cdict;
import juloo.keyboard2.Config;
import juloo.keyboard2.DirectBootAwarePreferences;
import juloo.keyboard2.Logs;
import juloo.keyboard2.Utils;

/** Manage and load installed dictionaries. */
public final class Dictionaries
{
  public static Dictionaries instance(Context ctx)
  {
    if (_instance == null)
    {
      // Device protected storage so the installed dictionaries are known during
      // direct boot, when credential protected storage is locked.
      SharedPreferences prefs =
        DirectBootAwarePreferences.get_protected_prefs(ctx, "dictionaries");
      _instance = new Dictionaries(ctx, prefs);
    }
    return _instance;
  }

  /** Load the given dictionary and set it as the current dictionary in
      [config]. If [name] is null, unset the current dictionary. */
  public void set_current_dictionary(Config config, String name)
  {
    config.current_dictionary_name = null;
    config.current_dictionary = null;
    config.emoji_dictionary = null;
    if (name == null)
      return;
    Cdict[] dicts = load(name);
    if (dicts == null)
      return;
    config.current_dictionary_name = name;
    config.current_dictionary = find_by_name(dicts, "main");
    config.emoji_dictionary = find_by_name(dicts, "emoji");
  }

  /** Util for finding a dictionary by name. Returns [null] if not found. */
  public static Cdict find_by_name(Cdict[] dicts, String name)
  {
    for (Cdict d : dicts)
      if (d.name.equals(name))
        return d;
    return null;
  }

  /** Load an installed dictionary. Return [null] if the requested dictionary
      is not installed or the dictionary couldn't be loaded. */
  public Cdict[] load(String dict_name)
  {
    if (_loaded_dictionaries.containsKey(dict_name))
      return _loaded_dictionaries.get(dict_name);
    migrate_prefs();
    Cdict[] dict = load_uncached(dict_name);
    // Don't remember failures, the dictionary files can't be read until the
    // device is unlocked.
    if (dict != null)
      _loaded_dictionaries.put(dict_name, dict);
    return dict;
  }

  public Set<String> get_installed()
  {
    migrate_prefs();
    return _installed_dictionaries;
  }

  /** The selected dictionary for the current layout. */
  public String get_selected(Config config)
  {
    return _shared_prefs.getString(dict_selection_pref_name(config), null);
  }

  /** Set the dictionary returned by [get_selected()] for the current layout. */
  public void set_selected(Config config, String dict_name)
  {
    _shared_prefs.edit()
      .putString(dict_selection_pref_name(config), dict_name)
      .apply();
  }

  /** The installed dictionary to switch to from [current]. Return [null] if
      there isn't exactly one alternative, the user must choose from a list. */
  public static String other_dictionary(Set<String> installed, String current)
  {
    if (installed.size() != 2 || !installed.contains(current))
      return null;
    for (String name : installed)
      if (!name.equals(current))
        return name;
    return null;
  }

  /** The main dictionaries of the [chosen] languages, indexed by name. [null] if
      [current] is not one of them or if there is no other. */
  public Map<String, Cdict> load_together(Set<String> chosen, String current)
  {
    if (!chosen.contains(current))
      return null;
    Map<String, Cdict> results = new TreeMap<String, Cdict>();
    for (String name : chosen)
    {
      Cdict[] dicts = load(name);
      Cdict main = (dicts == null) ? null : find_by_name(dicts, "main");
      if (main != null)
        results.put(name, main);
    }
    return (results.size() < 2 || !results.containsKey(current)) ? null : results;
  }

  /** Short label for a dictionary, for example ["DE"] for ["de_CH"]. The region
      is included if an other installed dictionary has the same language. */
  public static String short_label(Set<String> installed, String dict_name)
  {
    String lang = language_of(dict_name);
    for (String name : installed)
      if (!name.equals(dict_name) && language_of(name).equals(lang))
        return language_tag(dict_name).toUpperCase(Locale.ROOT);
    return lang.toUpperCase(Locale.ROOT);
  }

  /** Language tag of a dictionary, for example ["de-CH"] for ["de_CH"]. */
  public static String language_tag(String dict_name)
  {
    return dict_name.replace('_', '-');
  }

  static String language_of(String dict_name)
  {
    return language_tag(dict_name).split("-", 2)[0];
  }

  public void install(String dict_name, byte[] data) throws IOException
  {
    FileOutputStream outp = _context.openFileOutput(dict_file_name(dict_name),
        Context.MODE_PRIVATE);
    outp.write(data);
    outp.close();
    set_installed(dict_name);
  }

  /** Return the absolute path used to store the dictionary with the given
      name. Return the same result whether the dictionary is installed or not. */
  public File get_install_location(String dict_name)
  {
    return _context.getFileStreamPath(dict_file_name(dict_name));
  }

  /** Declare a dictionary as installed. A dictionary file must exist at the
      path returned by [get_install_location(dict_name)]. */
  public void set_installed(String dict_name)
  {
    _installed_dictionaries.add(dict_name);
    _loaded_dictionaries.remove(dict_name);
    save();
  }

  public void uninstall(String dict_name)
  {
    _context.deleteFile(dict_file_name(dict_name));
    _installed_dictionaries.remove(dict_name);
    _loaded_dictionaries.remove(dict_name);
    save();
  }

  /** Private */

  Context _context;
  Set<String> _installed_dictionaries;
  SharedPreferences _shared_prefs;
  Map<String, Cdict[]> _loaded_dictionaries;
  /** Whether the list of installed dictionaries might still have to be copied
      from credential protected storage, used by older versions. */
  boolean _need_migration;

  static Dictionaries _instance = null;

  static final String PREF_INSTALLED_DICTS = "installed";

  Dictionaries(Context ctx, SharedPreferences prefs)
  {
    _context = ctx;
    _shared_prefs = prefs;
    _installed_dictionaries = new HashSet();
    _loaded_dictionaries = new TreeMap<String, Cdict[]>();
    Set<String> installed = prefs.getStringSet(PREF_INSTALLED_DICTS, null);
    if (installed != null)
      _installed_dictionaries.addAll(installed);
    _need_migration = installed == null;
    migrate_prefs();
  }

  /** Fails when the device is locked, in which case it is attempted again
      later. */
  void migrate_prefs()
  {
    if (!_need_migration)
      return;
    try
    {
      Set<String> s =
        _context.getSharedPreferences("dictionaries", Context.MODE_PRIVATE)
        .getStringSet(PREF_INSTALLED_DICTS, null);
      _need_migration = false;
      if (s != null)
      {
        _installed_dictionaries.addAll(s);
        save();
      }
    }
    catch (Exception e)
    {
      Logs.exn("", e);
    }
  }

  Cdict[] load_uncached(String dict_name)
  {
    if (!_installed_dictionaries.contains(dict_name))
      return null;
    try
    {
      byte[] data = Utils.read_all_bytes(
          _context.openFileInput(dict_file_name(dict_name)));
      return Cdict.of_bytes(data);
    }
    catch (IOException e) { return null; }
    catch (Cdict.ConstructionError e)
    {
      // The dictionary was installed by a version of the app that used an older
      // format. Forget it so that it can be downloaded again.
      Logs.exn(dict_name, e);
      _installed_dictionaries.remove(dict_name);
      save();
      return null;
    }
  }

  void save()
  {
    _shared_prefs.edit()
      .putStringSet(PREF_INSTALLED_DICTS, _installed_dictionaries)
      .commit();
  }

  static String dict_file_name(String dict_name)
  {
    return dict_name + ".dict";
  }

  static String dict_selection_pref_name(Config config)
  {
    return dict_selection_pref_name(config.current_layout_index());
  }

  /** Doesn't depend on the current subtype, changing it must not override the
      dictionary chosen by the user. */
  static String dict_selection_pref_name(int layout_index)
  {
    return "selection:layout-" + layout_index;
  }
}
