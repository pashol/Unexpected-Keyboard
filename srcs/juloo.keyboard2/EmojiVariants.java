package juloo.keyboard2;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Remember which skin tone was last picked for each emojis. */
public final class EmojiVariants
{
  static final String PREF = "emoji_preferred_variants";

  /** Variants indexed by their base emoji. [null] when not loaded. */
  static Map<Emoji, Emoji> _preferred = null;

  /** The emoji to show in place of [base]. */
  public static Emoji preferred(Context ctx, Emoji base)
  {
    load(ctx);
    Emoji e = (_preferred == null) ? null : _preferred.get(base);
    return (e == null) ? base : e;
  }

  /** [emoji] can be a base emoji, in which case the preference is removed. */
  public static void set_preferred(Context ctx, Emoji emoji)
  {
    load(ctx);
    if (_preferred == null)
      return;
    if (emoji.base() == emoji)
      _preferred.remove(emoji);
    else
      _preferred.put(emoji.base(), emoji);
    Set<String> saved = new HashSet<String>();
    for (Emoji e : _preferred.values())
      saved.add(e.toString());
    prefs(ctx).edit().putStringSet(PREF, saved).apply();
  }

  static void load(Context ctx)
  {
    if (_preferred != null)
      return;
    Set<String> saved;
    // Storage might not be available (eg. the device is locked), try again
    // later.
    try { saved = prefs(ctx).getStringSet(PREF, null); }
    catch (Exception _e) { return; }
    _preferred = new HashMap<Emoji, Emoji>();
    if (saved == null)
      return;
    for (String s : saved)
    {
      Emoji e = Emoji.getEmojiByString(s);
      if (e != null && e.base() != e)
        _preferred.put(e.base(), e);
    }
  }

  static SharedPreferences prefs(Context ctx)
  {
    return ctx.getSharedPreferences("emoji_last_use", Context.MODE_PRIVATE);
  }
}
