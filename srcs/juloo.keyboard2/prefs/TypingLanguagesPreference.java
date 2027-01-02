package juloo.keyboard2.prefs;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.MultiSelectListPreference;
import android.preference.Preference;
import android.util.AttributeSet;
import android.widget.Toast;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import juloo.keyboard2.R;
import juloo.keyboard2.dict.Dictionaries;
import juloo.keyboard2.dict.SupportedDictionaries;

/** Choose the languages that are typed at the same time among the installed
    dictionaries. Fewer than two languages turns the feature off. */
public final class TypingLanguagesPreference extends MultiSelectListPreference
  implements Preference.OnPreferenceChangeListener
{
  public static final String KEY = "typing_languages";

  /** The dictionaries stay in memory and are all searched for each letter. */
  public static final int MAX_LANGUAGES = 3;

  public TypingLanguagesPreference(Context context, AttributeSet attrs)
  {
    super(context, attrs);
    setKey(KEY);
    setOnPreferenceChangeListener(this);
    refresh_entries();
  }

  /** Names of dictionaries, which might not be installed anymore. */
  public static Set<String> get(SharedPreferences prefs)
  {
    return prefs.getStringSet(KEY, Collections.<String>emptySet());
  }

  /** Must be called when dictionaries might have been installed. */
  public void refresh_entries()
  {
    Set<String> installed =
      new TreeSet<String>(Dictionaries.instance(getContext()).get_installed());
    SupportedDictionaries sd =
      SupportedDictionaries.get(getContext().getResources());
    CharSequence[] names = new CharSequence[installed.size()];
    int i = 0;
    for (String name : installed)
      names[i++] = sd.get_display_name(name);
    setEntries(names);
    setEntryValues(installed.toArray(new CharSequence[0]));
    setEnabled(installed.size() >= 2);
    refresh_summary(getValues());
  }

  @Override
  protected void onSetInitialValue(boolean restore, Object default_value)
  {
    super.onSetInitialValue(restore, default_value);
    refresh_summary(getValues());
  }

  @Override
  protected void onClick()
  {
    // Forget the dictionaries that were uninstalled, they can't be unchecked.
    setValues(installed_only(getValues()));
    super.onClick();
  }

  @Override
  public boolean onPreferenceChange(Preference p, Object value)
  {
    Set<String> names = (Set<String>)value;
    if (names.size() > MAX_LANGUAGES)
    {
      Toast.makeText(getContext(), getContext().getString(
            R.string.pref_typing_languages_too_many, MAX_LANGUAGES),
          Toast.LENGTH_LONG).show();
      return false;
    }
    refresh_summary(names);
    return true;
  }

  private Set<String> installed_only(Set<String> names)
  {
    Set<String> results = new HashSet<String>(names);
    results.retainAll(Dictionaries.instance(getContext()).get_installed());
    return results;
  }

  private void refresh_summary(Set<String> names)
  {
    Set<String> installed = new TreeSet<String>(installed_only(names));
    if (getEntryValues() != null && getEntryValues().length < 2)
      setSummary(R.string.pref_typing_languages_not_installed);
    else if (installed.size() < 2)
      setSummary(R.string.pref_typing_languages_off);
    else
    {
      SupportedDictionaries sd =
        SupportedDictionaries.get(getContext().getResources());
      StringBuilder b = new StringBuilder();
      for (String name : installed)
        b.append((b.length() == 0) ? "" : ", ").append(sd.get_display_name(name));
      setSummary(b.toString());
    }
  }
}
