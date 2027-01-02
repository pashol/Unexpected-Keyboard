package juloo.keyboard2;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.util.List;
import juloo.keyboard2.suggestions.CandidatesView;

/** Shown above the keyboard while searching for an emoji. What is typed is
    captured from [KeyEventHandler] and is not sent to the app. */
public final class EmojiSearchView extends LinearLayout
  implements KeyEventHandler.TextCapture
{
  static final int MAX_RESULTS = 40;

  /** Loaded the first time it's needed. */
  static EmojiSearch _search = null;

  final StringBuilder _query = new StringBuilder();
  Callback _callback = null;
  EmojiVariantsPopup _variants_popup = null;
  TextView _query_view;
  HorizontalScrollView _results_scroll;
  ViewGroup _results_view;

  public EmojiSearchView(Context context, AttributeSet attrs)
  {
    super(context, attrs);
  }

  @Override
  protected void onFinishInflate()
  {
    super.onFinishInflate();
    _query_view = (TextView)findViewById(R.id.emoji_search_query);
    _results_scroll = (HorizontalScrollView)findViewById(R.id.emoji_search_scroll);
    _results_view = (ViewGroup)findViewById(R.id.emoji_search_results);
    findViewById(R.id.emoji_search_close).setOnClickListener(
        new View.OnClickListener()
        {
          @Override
          public void onClick(View _v) { capture_cancel(); }
        });
  }

  public void start(Config config, Callback callback)
  {
    _callback = callback;
    load(getResources());
    Emoji.init(getResources());
    ViewGroup.LayoutParams p = getLayoutParams();
    p.height = CandidatesView.row_height(config);
    setLayoutParams(p);
    _query.setLength(0);
    refresh();
    setVisibility(View.VISIBLE);
  }

  public void stop()
  {
    _callback = null;
    dismiss_variants();
    setVisibility(View.GONE);
    _results_view.removeAllViews();
  }

  static void load(Resources res)
  {
    if (_search != null)
      return;
    try (Reader r = new InputStreamReader(
          res.openRawResource(R.raw.emoji_names), "UTF-8"))
    {
      _search = new EmojiSearch(r);
    }
    catch (IOException e) { Logs.exn("Failed to load emoji names", e); }
  }

  void refresh()
  {
    _query_view.setText(_query);
    _results_view.removeAllViews();
    _results_scroll.scrollTo(0, 0);
    // Leave the whole row to the hint when nothing is typed.
    _results_scroll.setVisibility(_query.length() == 0 ? View.GONE : View.VISIBLE);
    if (_search == null)
      return;
    List<String> results = _search.search(_query.toString(), MAX_RESULTS);
    Context ctx = new ContextThemeWrapper(getContext(), R.style.emojiSearchResult);
    Typeface font = EmojiFont.get(getContext(), Config.globalConfig());
    for (String result : results)
    {
      final Emoji e = Emoji.getEmojiByString(result);
      if (e == null)
        continue;
      final String emoji = EmojiVariants.preferred(ctx, e).toString();
      TextView v = new TextView(ctx);
      v.setTypeface(font);
      v.setText(emoji);
      v.setOnClickListener(new View.OnClickListener()
          {
            @Override
            public void onClick(View _v) { pick(emoji); }
          });
      if (!e.variants().isEmpty())
        v.setOnLongClickListener(new View.OnLongClickListener()
            {
              @Override
              public boolean onLongClick(View v)
              {
                show_variants(v, e);
                return true;
              }
            });
      _results_view.addView(v, new LayoutParams(LayoutParams.WRAP_CONTENT,
            LayoutParams.MATCH_PARENT));
    }
  }

  void show_variants(View anchor, Emoji base)
  {
    dismiss_variants();
    _variants_popup = new EmojiVariantsPopup((View)getParent(), anchor, base,
        EmojiVariants.preferred(getContext(), base),
        new EmojiVariantsPopup.Callback()
        {
          @Override
          public void emoji_variant_picked(Emoji emoji)
          {
            EmojiVariants.set_preferred(getContext(), emoji);
            pick(emoji.toString());
          }
        });
  }

  void dismiss_variants()
  {
    if (_variants_popup != null)
      _variants_popup.dismiss();
    _variants_popup = null;
  }

  void pick(String emoji)
  {
    if (_callback != null)
      _callback.emoji_search_picked(emoji);
  }

  @Override
  public void capture_text(String text)
  {
    _query.append(text);
    refresh();
  }

  @Override
  public void capture_backspace()
  {
    int len = _query.length();
    if (len == 0)
      return;
    _query.setLength(_query.offsetByCodePoints(len, -1));
    refresh();
  }

  @Override
  public void capture_clear()
  {
    _query.setLength(0);
    refresh();
  }

  /** Enter the first result. */
  @Override
  public void capture_enter()
  {
    if (_results_view.getChildCount() > 0)
      pick(((TextView)_results_view.getChildAt(0)).getText().toString());
  }

  @Override
  public void capture_cancel()
  {
    if (_callback != null)
      _callback.emoji_search_cancelled();
  }

  public static interface Callback
  {
    public void emoji_search_picked(String emoji);
    public void emoji_search_cancelled();
  }
}
