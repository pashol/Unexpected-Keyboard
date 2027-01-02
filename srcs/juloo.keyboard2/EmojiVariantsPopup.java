package juloo.keyboard2;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Build.VERSION;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import java.util.List;

/** Shows the skin tones of an emoji. The popup window covers the entire
    keyboard to make sure that a tap outside of the panel only closes it. */
public final class EmojiVariantsPopup
{
  /** Number of skin tones. The first column contains the base emoji. */
  static final int TONES = 5;

  final PopupWindow _window;

  /** [keyboard] is the view to cover. [anchor] is a descendant of it. */
  public EmojiVariantsPopup(View keyboard, View anchor, Emoji base,
      Emoji selected, final Callback callback)
  {
    Context ctx = keyboard.getContext();
    int width = keyboard.getWidth();
    int height = keyboard.getHeight();
    // The keyboard extends below the navigation bar.
    int usable_height = height - bottom_inset(keyboard);
    List<Emoji> variants = base.variants();
    int rows = (variants.size() + TONES - 1) / TONES;
    int padding = (int)dp(ctx, 4);
    int cell = (int)Math.min(dp(ctx, 46), Math.min(
          (width - 2 * padding) / (float)(TONES + 1),
          (usable_height - 2 * padding) / (float)rows));

    GridLayout panel = new GridLayout(ctx);
    panel.setColumnCount(TONES + 1);
    panel.setRowCount(rows);
    panel.setPadding(padding, padding, padding, padding);
    panel.setBackgroundResource(R.drawable.emoji_variants_background);
    panel.setClickable(true); // Don't close when tapping between emojis
    Typeface font = EmojiFont.get(ctx, Config.globalConfig());
    add_cell(panel, base, selected, font, cell, 0, 0, callback);
    for (int i = 0; i < variants.size(); i++)
      add_cell(panel, variants.get(i), selected, font, cell, i / TONES,
          1 + i % TONES, callback);

    int panel_width = cell * (TONES + 1) + 2 * padding;
    int panel_height = cell * rows + 2 * padding;
    int[] keyboard_pos = new int[2];
    int[] anchor_pos = new int[2];
    keyboard.getLocationInWindow(keyboard_pos);
    anchor.getLocationInWindow(anchor_pos);
    FrameLayout.LayoutParams p =
      new FrameLayout.LayoutParams(panel_width, panel_height, Gravity.TOP | Gravity.LEFT);
    p.leftMargin = clamp(anchor_pos[0] - keyboard_pos[0]
        + (anchor.getWidth() - panel_width) / 2, width - panel_width);
    // Above the emoji if there's enough room, otherwise below.
    int anchor_top = anchor_pos[1] - keyboard_pos[1];
    int top = anchor_top - panel_height;
    if (top < 0)
      top = anchor_top + anchor.getHeight();
    p.topMargin = clamp(top, usable_height - panel_height);

    FrameLayout cover = new FrameLayout(ctx);
    cover.addView(panel, p);
    cover.setOnClickListener(new View.OnClickListener()
        {
          @Override
          public void onClick(View _v) { dismiss(); }
        });
    _window = new PopupWindow(cover, width, height);
    _window.setClippingEnabled(false);
    _window.showAtLocation(keyboard, Gravity.TOP | Gravity.LEFT,
        keyboard_pos[0], keyboard_pos[1]);
  }

  void add_cell(GridLayout panel, final Emoji emoji, Emoji selected,
      Typeface font, int size, int row, int column, final Callback callback)
  {
    TextView v = new TextView(panel.getContext());
    v.setTypeface(font);
    v.setText(emoji.toString());
    v.setTextColor(0xFF000000); // Opaque, emojis have their own colors
    v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.62f);
    v.setGravity(Gravity.CENTER);
    v.setIncludeFontPadding(false);
    if (emoji == selected)
      v.setBackgroundResource(R.drawable.emoji_variants_selected);
    v.setOnClickListener(new View.OnClickListener()
        {
          @Override
          public void onClick(View _v)
          {
            dismiss();
            callback.emoji_variant_picked(emoji);
          }
        });
    GridLayout.LayoutParams p = new GridLayout.LayoutParams(
        GridLayout.spec(row), GridLayout.spec(column));
    p.width = size;
    p.height = size;
    panel.addView(v, p);
  }

  public void dismiss()
  {
    _window.dismiss();
  }

  @SuppressWarnings("deprecation")
  static int bottom_inset(View v)
  {
    if (VERSION.SDK_INT < 23 || v.getRootWindowInsets() == null)
      return 0;
    return v.getRootWindowInsets().getSystemWindowInsetBottom();
  }

  static int clamp(int x, int max)
  {
    return Math.max(0, Math.min(x, max));
  }

  static float dp(Context ctx, float x)
  {
    return x * ctx.getResources().getDisplayMetrics().density;
  }

  public static interface Callback
  {
    public void emoji_variant_picked(Emoji emoji);
  }
}
