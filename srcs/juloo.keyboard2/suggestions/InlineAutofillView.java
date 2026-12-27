package juloo.keyboard2.suggestions;

import android.annotation.TargetApi;
import android.content.Context;
import android.os.Bundle;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.util.Size;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InlineSuggestion;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.inline.InlineContentView;
import android.widget.inline.InlinePresentationSpec;
import androidx.autofill.inline.UiVersions;
import androidx.autofill.inline.v1.InlineSuggestionUi;
import java.util.Collections;
import java.util.List;
import juloo.keyboard2.Config;
import juloo.keyboard2.R;

/** Shows the suggestions of the autofill service (passwords, one-time codes)
    in place of the candidates view. The content of the suggestions is rendered
    by the system and is not accessible to the keyboard. */
public final class InlineAutofillView extends HorizontalScrollView
{
  static final int MAX_SUGGESTIONS = 6;

  /** Incremented to ignore the suggestions that are inflated too late. */
  int _generation = 0;
  boolean _has_suggestions = false;
  ViewGroup _items;

  public InlineAutofillView(Context context, AttributeSet attrs)
  {
    super(context, attrs);
  }

  @Override
  protected void onFinishInflate()
  {
    super.onFinishInflate();
    _items = (ViewGroup)findViewById(R.id.inline_autofill_items);
  }

  public boolean has_suggestions()
  {
    return _has_suggestions;
  }

  public void refresh_config(Config config)
  {
    ViewGroup.LayoutParams p = getLayoutParams();
    p.height = CandidatesView.row_height(config);
    setLayoutParams(p);
  }

  /** Describe the suggestions that can be shown to the autofill service. */
  @TargetApi(30)
  public static InlineSuggestionsRequest create_request(Context ctx, Config config)
  {
    DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
    int height = CandidatesView.row_height(config);
    Size min = new Size((int)(48 * dm.density), Math.min(height, (int)(40 * dm.density)));
    Size max = new Size(Math.max(min.getWidth(), dm.widthPixels * 2 / 3), height);
    // Autofill services ignore requests that don't specify a supported style.
    Bundle style = UiVersions.newStylesBuilder()
      .addStyle(InlineSuggestionUi.newStyleBuilder().build())
      .build();
    InlinePresentationSpec spec =
      new InlinePresentationSpec.Builder(min, max).setStyle(style).build();
    return new InlineSuggestionsRequest.Builder(Collections.singletonList(spec))
      .setMaxSuggestionCount(MAX_SUGGESTIONS)
      .build();
  }

  /** Suggestions are inflated asynchronously. [on_change] is called when
      [has_suggestions()] might have changed. */
  @TargetApi(30)
  public void set_suggestions(List<InlineSuggestion> suggestions,
      final Runnable on_change)
  {
    final int generation = ++_generation;
    final int count = suggestions.size();
    if (count == 0)
    {
      show(new View[0], on_change);
      return;
    }
    final View[] views = new View[count];
    final int[] remaining = { count };
    Size size = new Size(ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT);
    for (int i = 0; i < count; i++)
    {
      final int index = i;
      suggestions.get(i).inflate(getContext(), size,
          getContext().getMainExecutor(), (InlineContentView v) -> {
            views[index] = v; // Might be [null]
            if (--remaining[0] == 0 && generation == _generation)
              show(views, on_change);
          });
    }
  }

  void show(View[] views, Runnable on_change)
  {
    _items.removeAllViews();
    int margin = getResources().getDimensionPixelSize(R.dimen.candidates_gap);
    for (View v : views)
    {
      if (v == null)
        continue;
      // Keep the size set by the system, [WRAP_CONTENT] would fill the row.
      LinearLayout.LayoutParams p =
        new LinearLayout.LayoutParams(v.getLayoutParams());
      p.setMarginStart(margin);
      _items.addView(v, p);
    }
    _has_suggestions = _items.getChildCount() > 0;
    scrollTo(0, 0);
    on_change.run();
  }
}
