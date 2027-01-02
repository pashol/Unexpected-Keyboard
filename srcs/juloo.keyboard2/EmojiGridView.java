package juloo.keyboard2;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.ContextThemeWrapper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class EmojiGridView extends GridView
  implements GridView.OnItemClickListener, GridView.OnItemLongClickListener
{
  public static final int GROUP_LAST_USE = -1;

  private static final String LAST_USE_PREF = "emoji_last_use";

  /** Distance to travel horizontally to change the group. */
  private static final int SWIPE_DIST_DP = 32;

  private List<Emoji> _emojiArray;
  private HashMap<Emoji, Integer> _lastUsed;
  private int _group = 0;
  private GroupListener _group_listener = null;
  private EmojiVariantsPopup _variants_popup = null;

  /** Horizontal swipes, see [onTouchEvent]. */
  private enum Gesture { Undecided, Swipe, Other }
  private Gesture _gesture = Gesture.Other;
  /** Whether the group already changed during the current swipe. */
  private boolean _swiped = false;
  private float _down_x;
  private float _down_y;
  private final float _touch_slop;
  private final float _swipe_dist;

  /*
   ** TODO: adapt column width and emoji size
   ** TODO: use ArraySet instead of Emoji[]
   */
  public EmojiGridView(Context context, AttributeSet attrs)
  {
    super(context, attrs);
    Emoji.init(context.getResources());
    setOnItemClickListener(this);
    setOnItemLongClickListener(this);
    _touch_slop = ViewConfiguration.get(context).getScaledTouchSlop();
    _swipe_dist = SWIPE_DIST_DP * getResources().getDisplayMetrics().density;
    loadLastUsed();
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();

    setEmojiGroup(getDefaultEmojiGroup());
  }

  @Override
  protected void onDetachedFromWindow()
  {
    dismiss_variants();
    super.onDetachedFromWindow();
  }

  public void set_group_listener(GroupListener listener)
  {
    _group_listener = listener;
    listener.emoji_group_changed(_group);
  }

  public int getDefaultEmojiGroup()
  {
    return (_lastUsed.isEmpty()) ? 0 : GROUP_LAST_USE;
  }

  public void setEmojiGroup(int group)
  {
    _group = group;
    _emojiArray = (group == GROUP_LAST_USE) ? getLastEmojis() : Emoji.getEmojisByGroup(group);
    setAdapter(new EmojiViewAdpater(getContext(), _emojiArray, group != GROUP_LAST_USE));
    if (_group_listener != null)
      _group_listener.emoji_group_changed(group);
  }

  /** Show the next or the previous group. Do nothing at both ends. */
  void move_group(int delta)
  {
    int group = _group + delta;
    int first = _lastUsed.isEmpty() ? 0 : GROUP_LAST_USE;
    if (group >= first && group < Emoji.getNumGroups())
      setEmojiGroup(group);
  }

  /** Change the group on horizontal swipes. Other gestures are handled by
      [GridView]. */
  @Override
  public boolean onTouchEvent(MotionEvent ev)
  {
    switch (ev.getActionMasked())
    {
      case MotionEvent.ACTION_DOWN:
        _gesture = Gesture.Undecided;
        _swiped = false;
        _down_x = ev.getX();
        _down_y = ev.getY();
        break;
      case MotionEvent.ACTION_POINTER_DOWN:
        if (_gesture == Gesture.Undecided)
          _gesture = Gesture.Other;
        break;
      case MotionEvent.ACTION_MOVE:
        float dx = ev.getX() - _down_x;
        float dy = ev.getY() - _down_y;
        if (_gesture == Gesture.Undecided)
        {
          if (Math.abs(dx) > _touch_slop && Math.abs(dx) > Math.abs(dy) * 1.5f)
          {
            _gesture = Gesture.Swipe;
            // Don't scroll and don't enter the emoji that was touched.
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.onTouchEvent(cancel);
            cancel.recycle();
          }
          else if (Math.abs(dy) > _touch_slop)
            _gesture = Gesture.Other;
        }
        if (_gesture == Gesture.Swipe && Math.abs(dx) > _swipe_dist
            && !_swiped)
        {
          _swiped = true;
          move_group(dx < 0 ? 1 : -1);
        }
        break;
    }
    if (_gesture == Gesture.Swipe)
      return true;
    return super.onTouchEvent(ev);
  }

  public void onItemClick(AdapterView<?> parent, View v, int pos, long id)
  {
    enter_emoji(((EmojiView)v).get_emoji());
  }

  @Override
  public boolean onItemLongClick(AdapterView<?> parent, View v, int pos, long id)
  {
    Emoji base = _emojiArray.get(pos).base();
    if (base.variants().isEmpty())
      return false;
    _gesture = Gesture.Other;
    dismiss_variants();
    _variants_popup = new EmojiVariantsPopup((View)getParent(), v, base,
        ((EmojiView)v).get_emoji(), new EmojiVariantsPopup.Callback()
        {
          @Override
          public void emoji_variant_picked(Emoji emoji)
          {
            EmojiVariants.set_preferred(getContext(), emoji);
            enter_emoji(emoji);
            ((BaseAdapter)getAdapter()).notifyDataSetChanged();
          }
        });
    return true;
  }

  private void dismiss_variants()
  {
    if (_variants_popup != null)
      _variants_popup.dismiss();
    _variants_popup = null;
  }

  /** Send an emoji to the editor and remember that it was used. */
  public void enter_emoji(Emoji emoji)
  {
    Config config = Config.globalConfig();
    Integer used = _lastUsed.get(emoji);
    _lastUsed.put(emoji, (used == null) ? 1 : used.intValue() + 1);
    config.handler.key_up(emoji.kv(), Pointers.Modifiers.EMPTY);
    saveLastUsed(); // TODO: opti
  }

  private List<Emoji> getLastEmojis()
  {
    List<Emoji> list = new ArrayList<>(_lastUsed.keySet());
    Collections.sort(list, new Comparator<Emoji>()
        {
          public int compare(Emoji a, Emoji b)
          {
            return _lastUsed.get(b) - _lastUsed.get(a);
          }
        });
    return list;
  }

  private void saveLastUsed()
  {
    SharedPreferences.Editor edit;
    try { edit = emojiSharedPreferences().edit(); }
    catch (Exception _e) { return; }
    HashSet<String> set = new HashSet<String>();
    for (Emoji emoji : _lastUsed.keySet())
      set.add(String.valueOf(_lastUsed.get(emoji)) + "-" + emoji.kv().getString());
    edit.putStringSet(LAST_USE_PREF, set);
    edit.apply();
  }

  private void loadLastUsed()
  {
    _lastUsed = new HashMap<Emoji, Integer>();
    SharedPreferences prefs;
    // Storage might not be available (eg. the device is locked), avoid
    // crashing.
    try { prefs = emojiSharedPreferences(); }
    catch (Exception _e) { return; }
    Set<String> lastUseSet = prefs.getStringSet(LAST_USE_PREF, null);
    if (lastUseSet != null)
      for (String emojiData : lastUseSet)
      {
        String[] data = emojiData.split("-", 2);
        Emoji emoji;
        if (data.length != 2)
          continue ;
        emoji = Emoji.getEmojiByString(data[1]);
        if (emoji == null)
          continue ;
        _lastUsed.put(emoji, Integer.valueOf(data[0]));
      }
  }

  SharedPreferences emojiSharedPreferences()
  {
    return getContext().getSharedPreferences("emoji_last_use", Context.MODE_PRIVATE);
  }

  static class EmojiView extends TextView
  {
    private Emoji _emoji = null;
    private Paint _marker_paint = null;
    private final Path _marker = new Path();

    public EmojiView(Context context)
    {
      super(context);
    }

    public Emoji get_emoji()
    {
      return _emoji;
    }

    public void setEmoji(Emoji emoji)
    {
      _emoji = emoji;
      setText(emoji.kv().getString());
    }

    /** Draw a small triangle in the corner of emojis that have variants. */
    @Override
    protected void onDraw(Canvas canvas)
    {
      super.onDraw(canvas);
      if (_emoji == null || _emoji.base().variants().isEmpty())
        return;
      if (_marker_paint == null)
      {
        _marker_paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        _marker_paint.setColor(getCurrentTextColor());
        _marker_paint.setAlpha(110);
      }
      float density = getResources().getDisplayMetrics().density;
      float size = 5 * density;
      float right = getWidth() - 2 * density;
      float bottom = getHeight() - 2 * density;
      _marker.reset();
      _marker.moveTo(right, bottom - size);
      _marker.lineTo(right, bottom);
      _marker.lineTo(right - size, bottom);
      _marker.close();
      canvas.drawPath(_marker, _marker_paint);
    }
  }

  static class EmojiViewAdpater extends BaseAdapter
  {
    Context _button_context;

    List<Emoji> _emojiArray;
    /** Whether to show the variant that was last picked for each emojis. */
    boolean _show_preferred;

    public EmojiViewAdpater(Context context, List<Emoji> emojiArray,
        boolean show_preferred)
    {
      _show_preferred = show_preferred;
      _button_context = new ContextThemeWrapper(context, R.style.emojiGridButton);
      _emojiArray = emojiArray;
    }

    public int getCount()
    {
      if (_emojiArray == null)
        return (0);
      return (_emojiArray.size());
    }

    public Object getItem(int pos)
    {
      return (_emojiArray.get(pos));
    }

    public long getItemId(int pos)
    {
      return (pos);
    }

    public View getView(int pos, View convertView, ViewGroup parent)
    {
      EmojiView view = (EmojiView)convertView;

      if (view == null)
      {
        view = new EmojiView(_button_context);
        view.setTypeface(EmojiFont.get(_button_context, Config.globalConfig()));
      }
      Emoji emoji = _emojiArray.get(pos);
      if (_show_preferred)
        emoji = EmojiVariants.preferred(_button_context, emoji);
      view.setEmoji(emoji);
      return view;
    }
  }

  public static interface GroupListener
  {
    public void emoji_group_changed(int group);
  }
}
