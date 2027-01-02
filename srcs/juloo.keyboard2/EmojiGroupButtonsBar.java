package juloo.keyboard2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.ContextThemeWrapper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout.LayoutParams;
import android.widget.LinearLayout;

public class EmojiGroupButtonsBar extends LinearLayout
  implements EmojiGridView.GroupListener
{
  private EmojiGridView _emoji_grid = null;

  public EmojiGroupButtonsBar(Context context, AttributeSet attrs)
  {
    super(context, attrs);
    Emoji.init(context.getResources());
    addView(this.new SearchButton(getContext()), button_layout_params());
    add_group(EmojiGridView.GROUP_LAST_USE, "\uD83D\uDD59");
    for (int i = 0; i < Emoji.getNumGroups(); i++)
    {
      Emoji first = Emoji.getEmojisByGroup(i).get(0);
      add_group(i, first.kv().getString());
    }
  }

  @Override
  protected void onAttachedToWindow()
  {
    super.onAttachedToWindow();
    get_emoji_grid().set_group_listener(this);
  }

  /** Highlight the current group. */
  @Override
  public void emoji_group_changed(int group)
  {
    for (int i = 0; i < getChildCount(); i++)
    {
      View v = getChildAt(i);
      if (v instanceof EmojiGroupButton)
        v.setSelected(((EmojiGroupButton)v)._group_id == group);
    }
  }

  void add_group(int id, String symbol)
  {
    addView(this.new EmojiGroupButton(getContext(), id, symbol),
        button_layout_params());
  }

  static LayoutParams button_layout_params()
  {
    return new LayoutParams(LayoutParams.FILL_PARENT, LayoutParams.WRAP_CONTENT, 1.f);
  }

  EmojiGridView get_emoji_grid()
  {
    if (_emoji_grid == null)
      _emoji_grid = (EmojiGridView)((ViewGroup)(getParent())).findViewById(R.id.emoji_grid);
    return _emoji_grid;
  }

  class SearchButton extends Button implements View.OnClickListener
  {
    public SearchButton(Context context)
    {
      super(new ContextThemeWrapper(context, R.style.emojiTypeButton), null, 0);
      setTypeface(EmojiFont.get(context, Config.globalConfig()));
      setText("\uD83D\uDD0D");
      setContentDescription(context.getString(R.string.emoji_search_hint));
      setOnClickListener(this);
    }

    @Override
    public void onClick(View _v)
    {
      Config.globalConfig().handler.key_up(
          KeyValue.getSpecialKeyByName("search_emoji"), Pointers.Modifiers.EMPTY);
    }
  }

  class EmojiGroupButton extends Button implements View.OnTouchListener
  {
    int _group_id;
    final Paint _selected_paint = new Paint();

    public EmojiGroupButton(Context context, int group_id, String symbol)
    {
      super(new ContextThemeWrapper(context, R.style.emojiTypeButton), null, 0);
      _group_id = group_id;
      setTypeface(EmojiFont.get(context, Config.globalConfig()));
      setText(symbol);
      setOnTouchListener(this);
    }

    /** Underline the current group. */
    @Override
    protected void onDraw(Canvas canvas)
    {
      super.onDraw(canvas);
      if (!isSelected())
        return;
      _selected_paint.setColor(getCurrentTextColor());
      float height = 2 * getResources().getDisplayMetrics().density;
      canvas.drawRect(0, getHeight() - height, getWidth(), getHeight(),
          _selected_paint);
    }

    public boolean onTouch(View view, MotionEvent event)
    {
      if (event.getAction() != MotionEvent.ACTION_DOWN)
        return false;
      get_emoji_grid().setEmojiGroup(_group_id);
      return true;
    }
  }
}
