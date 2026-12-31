package juloo.keyboard2.suggestions;

import android.app.Activity;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import juloo.keyboard2.R;
import juloo.keyboard2.dict.SupportedDictionaries;

/** List the blocked words. Unblocked words stay in the list, unchecked, until it
    is closed so that they can be blocked again. */
public class BlockedWordsActivity extends Activity
{
  @Override
  public void onCreate(Bundle savedInstanceState)
  {
    super.onCreate(savedInstanceState);
    setTitle(R.string.pref_blocked_words);
    setContentView(R.layout.blocked_words_activity);
    BlockedWords.init(this);
    final BlockedWords blocked = BlockedWords.instance();
    final List<String[]> words = (blocked == null) ?
      Collections.<String[]>emptyList() : blocked.sorted();
    final ListView list = (ListView)findViewById(R.id.blocked_words_list);
    list.setEmptyView(findViewById(R.id.blocked_words_empty));
    findViewById(R.id.blocked_words_help).setVisibility(
        words.isEmpty() ? View.GONE : View.VISIBLE);
    list.setAdapter(new ArrayAdapter<CharSequence>(this,
          android.R.layout.simple_list_item_multiple_choice, labels(words)));
    for (int i = 0; i < words.size(); i++)
      list.setItemChecked(i, true);
    list.setOnItemClickListener(new AdapterView.OnItemClickListener()
        {
          @Override
          public void onItemClick(AdapterView<?> _parent, View _v, int i, long _id)
          {
            String[] w = words.get(i);
            blocked.set_blocked(w[0], w[1], list.isItemChecked(i));
            // The change might not have been saved.
            list.setItemChecked(i, blocked.of(w[0]).contains(w[1]));
          }
        });
  }

  /** Each word is followed by the name of its dictionary in small. */
  private List<CharSequence> labels(List<String[]> words)
  {
    SupportedDictionaries dicts = SupportedDictionaries.get(getResources());
    List<CharSequence> results = new ArrayList<CharSequence>();
    for (String[] w : words)
    {
      SpannableString s =
        new SpannableString(w[1] + "\n" + dicts.get_display_name(w[0]));
      s.setSpan(new RelativeSizeSpan(0.75f), w[1].length(), s.length(),
          Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      results.add(s);
    }
    return results;
  }
}
