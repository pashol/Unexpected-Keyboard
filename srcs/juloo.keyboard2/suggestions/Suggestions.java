package juloo.keyboard2.suggestions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import juloo.cdict.Cdict;
import juloo.keyboard2.Config;
import juloo.keyboard2.ComposeKey;
import juloo.keyboard2.ComposeKeyData;
import juloo.keyboard2.Logs;
import juloo.keyboard2.Utils;
import juloo.keyboard2.prediction.PredictionCandidate;
import juloo.keyboard2.prediction.PredictionEngineController;
import juloo.keyboard2.prediction.PredictionRequest;

/** Keep track of the word being typed and provide suggestions for
    [CandidatesView]. */
public final class Suggestions
{
  /** Number of suggestions in [suggestions]. */
  public static final int MAX_COUNT = 3;

  /** Number of completions to consider when better frequencies are available. */
  static final int COMPLETIONS_TO_RANK = 40;
  /** How much more frequent a correction must be to come before a completion.
      Chosen with [tools/typing_benchmark.sh]. The first is on the scale of
      [PredictionEngine.word_frequency], the second of [Cdict.freq]. */
  static final int COMPLETION_ADVANTAGE_RANKED = 80;
  static final int COMPLETION_ADVANTAGE = 1;

  public static enum CandidateType
  {
    COMPLETION,
    NEXT_WORD
  }

  public static enum CandidateCase
  {
    DEFAULT,
    TITLE,
    UPPER
  }

  Callback _callback;
  Config _config;
  boolean _enabled;
  private PredictionEngineController _prediction_controller;
  private int _request_generation;
  /** Result of [predicted_followers] for [_followers_word]. */
  private String _followers_word = null;
  private List<String> _followers = Collections.<String>emptyList();
  private CandidateCase _candidate_case = CandidateCase.DEFAULT;

  /** Current suggestions. The best suggestion is at index [0]. */
  public String[] suggestions = new String[MAX_COUNT];
  /** Whether each suggestion slot was sourced from the personal dictionary. */
  public boolean[] personal_suggestions = new boolean[MAX_COUNT];
  /** How each suggestion slot is committed. */
  public CandidateType[] types = new CandidateType[MAX_COUNT];
  /** Number of suggestions at the beginning of the [suggestions] array that
      are not [null]. */
  public int count = 0;
  public String emoji_suggestion = null;
  public Suggestions(Callback c, Config conf)
  {
    this(c, conf, null);
  }

  public Suggestions(Callback c, Config conf, PredictionEngineController predictionController)
  {
    _callback = c;
    _config = conf;
    _prediction_controller = predictionController;
    clear();
  }

  public void set_prediction_controller(PredictionEngineController predictionController)
  {
    _prediction_controller = predictionController;
    _followers_word = null;
    clear();
  }

  public boolean set_candidate_case(CandidateCase candidateCase)
  {
    if (_candidate_case == candidateCase)
      return false;
    _candidate_case = candidateCase;
    return true;
  }

  public void started()
  {
    _enabled = _config.suggestions
      && _config.editor_config.should_show_candidates_view;
    clear();
  }

  public void currently_typed_word(String word, boolean sentence_start)
  {
    currently_typed_word(word, sentence_start, Collections.<String>emptyList());
  }

  public void currently_typed_word(String word, boolean sentence_start,
      List<String> preceding_words)
  {
    int generation = ++_request_generation;
    int candidate_count = 0;
    if (!_enabled)
    {
      Logs.debug("NextWord: routing emptyToken=" + (word.length() == 0)
          + " precedingWordCount=" + preceding_words.size()
          + " controllerPresent=" + (_prediction_controller != null)
          + " candidateCount=" + candidate_count);
      return;
    }
    // The end of the previous sentence says nothing about the current word.
    String previous_word = (sentence_start || preceding_words.isEmpty()) ? null :
      preceding_words.get(preceding_words.size() - 1);
    if (word.length() == 0 && !preceding_words.isEmpty()
        && (_prediction_controller != null || word_sequences() != null))
    {
      List<PredictionCandidate> candidates = add_learned(previous_word,
          (_prediction_controller == null) ?
          Collections.<PredictionCandidate>emptyList() :
          _prediction_controller.predict(
            new PredictionRequest(preceding_words, MAX_COUNT, generation)));
      candidate_count = candidates.size();
      if (generation == _request_generation)
        set_next_word_candidates(candidates);
    }
    else if (word.length() == 1 && previous_word != null)
      query_followers(word, previous_word);
    else if (word.length() < 2 || (_config.current_dictionary == null
          && word_sequences() == null && (!_config.user_dictionary_enabled || UserDictionary.instance() == null)))
      clear();
    else
      query_suggestions(word, sentence_start, previous_word);
    Logs.debug("NextWord: routing emptyToken=" + (word.length() == 0)
        + " precedingWordCount=" + preceding_words.size()
        + " controllerPresent=" + (_prediction_controller != null)
        + " candidateCount=" + candidate_count);
    if (_callback != null)
      _callback.set_suggestions(this);
  }

  void clear()
  {
    count = 0;
    for (int i = 0; i < MAX_COUNT; i++)
    {
      suggestions[i] = null;
      personal_suggestions[i] = false;
      types[i] = CandidateType.COMPLETION;
    }
    emoji_suggestion = null;
  }

  /** Replaces the word slots with append-only next-word candidates. */
  public void set_next_word_candidates(List<PredictionCandidate> candidates)
  {
    clear();
    for (int i = 0; i < candidates.size() && i < MAX_COUNT; i++)
    {
      suggestions[i] = candidates.get(i).text();
      types[i] = CandidateType.NEXT_WORD;
    }
    apply_candidate_case(suggestions, _candidate_case);
    count = count_suggestions(suggestions);
  }

  /** The words that the user types after an other or [null] if disabled. They
      are not shown in the editors that must not be learned from. */
  private WordSequences word_sequences()
  {
    return (_config != null && _config.use_word_sequences()
        && _config.editor_config != null && _config.editor_config.allow_learning)
      ? WordSequences.instance() : null;
  }

  /** Add the words that the user types after [previous_word] to the
      [predictions]. Words that were typed only once come last. */
  private List<PredictionCandidate> add_learned(String previous_word,
      List<PredictionCandidate> predictions)
  {
    WordSequences sequences = word_sequences();
    if (sequences == null || previous_word == null)
      return predictions;
    List<PredictionCandidate> results = new ArrayList<PredictionCandidate>();
    List<String> texts = new ArrayList<String>();
    for (String w : sequences.followers(previous_word, true))
      texts.add(w);
    for (PredictionCandidate c : predictions)
      if (!contains_ignore_case(texts, c.text()))
        texts.add(c.text());
    for (String w : sequences.followers(previous_word, false))
      if (!contains_ignore_case(texts, w))
        texts.add(w);
    for (String text : texts)
      results.add(new PredictionCandidate(text, 0));
    return results;
  }

  private static boolean contains_ignore_case(List<String> words, String word)
  {
    for (String w : words)
      if (w.equalsIgnoreCase(word))
        return true;
    return false;
  }

  /** Only suggest words that are likely in this context. */
  private void query_followers(String typed_word, String previous_word)
  {
    clear();
    List<String> words = longer_words(followers_of(previous_word),
        apply_substitutions(typed_word));
    for (int i = 0; i < words.size() && i < MAX_COUNT; i++)
      suggestions[i] = words.get(i);
    if (Character.isUpperCase(typed_word.charAt(0)))
      capitalize_results(suggestions);
    apply_candidate_case(suggestions, _candidate_case);
    count = count_suggestions(suggestions);
  }

  /** [previous_word] might be [null]. */
  int query_suggestions(String typed_word, boolean sentence_start, String previous_word)
  {
    Cdict dict = _config.current_dictionary;
    boolean first_char_upper = Character.isUpperCase(typed_word.charAt(0));
    String word = apply_substitutions(typed_word);
    for (int i = 0; i < MAX_COUNT; i++)
    {
      suggestions[i] = null;
      personal_suggestions[i] = false;
      types[i] = CandidateType.COMPLETION;
    }
    int i = 0;
    String exact_main_dictionary_result = null;
    if (dict != null)
    {
      // [word] has no diacritics. Prefer the word as it was typed to not
      // replace "schön" by "schon".
      exact_main_dictionary_result = find_typed_word(dict, typed_word);
      if (exact_main_dictionary_result != null)
        suggestions[i++] = exact_main_dictionary_result;
      Cdict.Result r_exact = dict.find(word);
      if (r_exact.found)
      {
        String result = dict.word(r_exact.index);
        if (exact_main_dictionary_result == null)
          exact_main_dictionary_result = result;
        if (!already_in(suggestions, i, result))
          suggestions[i++] = result;
      }
      if (should_lookup_alternate_case(r_exact.prefix_ptr))
      {
        Cdict.Result r_alt = dict.find(alternate_first_character(word));
        if (r_alt.found && i < MAX_COUNT)
        {
          String result = dict.word(r_alt.index);
          if (!already_in(suggestions, i, result))
            suggestions[i++] = result;
        }
      }
      List<String> completions = find_completions(dict, word, previous_word);
      // Disable corrections for small words
      List<String> corrections = (word.length() < 3 || i + 1 >= MAX_COUNT) ?
        Collections.<String>emptyList() : find_corrections(dict, word, i == 0);
      for (String result : merge_candidates(dict, completions, corrections,
            learned_followers(previous_word)))
        if (i < MAX_COUNT && !already_in(suggestions, i, result))
          suggestions[i++] = result;
    }
    else if (previous_word != null)
      for (String result : longer_words(followers_of(previous_word), word))
        if (i < MAX_COUNT)
          suggestions[i++] = result;
    boolean typed_word_is_personal = false;
    if (_config.user_dictionary_enabled && UserDictionary.instance() != null)
    {
      prepend_personal_candidates(suggestions, personal_suggestions,
          UserDictionary.instance().find_prefix(typed_word, 2));
      typed_word_is_personal = UserDictionary.instance().contains(typed_word);
    }
    if (exact_main_dictionary_result != null
        && (!typed_word_is_personal
          || exact_main_dictionary_result.equalsIgnoreCase(typed_word)))
      place_exact_dictionary_result_first(suggestions, personal_suggestions, types,
          exact_main_dictionary_result);
    boolean capitalize = first_char_upper
      || (sentence_start && _config.capitalize_suggestions_at_sentence_start);
    if (capitalize)
      capitalize_results(suggestions);
    place_typed_word_last(suggestions, personal_suggestions, types, capitalize
        ? Utils.capitalize_string(typed_word) : typed_word);
    emoji_suggestion = query_emoji(word); // word with substitutions applied
    apply_candidate_case(suggestions, _candidate_case);
    count = count_suggestions(suggestions);
    return count;
  }

  /** Words that are similar to [word], the most frequent first. */
  List<String> find_corrections(Cdict dict, String word, boolean search_swapped)
  {
    List<String> results = new ArrayList<String>();
    for (int index : dict.distance(word, 1, MAX_COUNT))
      results.add(dict.word(index));
    // Swapped letters are two editions, the distance search misses them.
    int swapped = search_swapped ? find_swapped_word(dict, word) : -1;
    if (swapped >= 0)
    {
      String result = dict.word(swapped);
      int score = frequency(dict, result);
      int i = 0;
      while (i < results.size() && frequency(dict, results.get(i)) > score)
        i++;
      results.add(i, result);
    }
    return results;
  }

  /** Completions come first unless a correction is much more frequent. Both
      lists stay in order. Completions that are [learned] are always first. */
  List<String> merge_candidates(Cdict dict, List<String> completions,
      List<String> corrections, List<String> learned)
  {
    int advantage = (_prediction_controller != null) ?
      COMPLETION_ADVANTAGE_RANKED : COMPLETION_ADVANTAGE;
    List<String> results = new ArrayList<String>();
    int next = 0;
    for (String completion : completions)
    {
      int score = frequency(dict, completion) + advantage;
      while (next < corrections.size() && !learned.contains(completion)
          && frequency(dict, corrections.get(next)) > score)
        results.add(corrections.get(next++));
      results.add(completion);
    }
    results.addAll(corrections.subList(next, corrections.size()));
    return results;
  }

  /** The predictions distinguish more frequencies than [Cdict.freq]. */
  int frequency(Cdict dict, String word)
  {
    if (_prediction_controller != null)
      return _prediction_controller.word_frequency(word);
    Cdict.Result r = dict.find(word);
    return r.found ? dict.freq(r.index) : -1;
  }

  /** Words starting with [word], the most likely first. [word] has no
      diacritics. */
  List<String> find_completions(Cdict dict, String word, String previous_word)
  {
    boolean ranked = _prediction_controller != null;
    final Map<String, Integer> scores = new LinkedHashMap<String, Integer>();
    // Nouns and names are capitalized in the dictionary.
    for (String prefix : new String[] { word, alternate_first_character(word) })
      for (int index : dict.suffixes(dict.find(prefix),
            ranked ? COMPLETIONS_TO_RANK : MAX_COUNT))
      {
        String result = dict.word(index);
        if (!scores.containsKey(result) && !result.equalsIgnoreCase(word))
          // The predictions distinguish more frequencies than [dict.freq].
          scores.put(result, ranked ? _prediction_controller.word_frequency(result)
              : dict.freq(index));
      }
    List<String> results = new ArrayList<String>(scores.keySet());
    Collections.sort(results, new Comparator<String>()
        {
          public int compare(String a, String b)
          { return scores.get(b).compareTo(scores.get(a)); }
        });
    if (previous_word == null)
      return results;
    List<String> in_context = longer_words(followers_of(previous_word), word);
    results.removeAll(in_context);
    in_context.addAll(results);
    return in_context;
  }

  /** The [words] that start with [prefix], which has no diacritics, and are
      longer. */
  static List<String> longer_words(List<String> words, String prefix)
  {
    List<String> results = new ArrayList<String>();
    String p = prefix.toLowerCase(Locale.ROOT);
    for (String w : words)
      if (w.length() > p.length()
          && apply_substitutions(w).toLowerCase(Locale.ROOT).startsWith(p))
        results.add(w);
    return results;
  }

  /** Words that the user often types after [previous_word]. */
  private List<String> learned_followers(String previous_word)
  {
    WordSequences sequences = word_sequences();
    return (sequences == null || previous_word == null) ?
      Collections.<String>emptyList() : sequences.followers(previous_word, true);
  }

  private List<String> followers_of(String previous_word)
  {
    List<String> results = new ArrayList<String>(learned_followers(previous_word));
    for (String w : predicted_followers(previous_word))
      if (!contains_ignore_case(results, w))
        results.add(w);
    WordSequences sequences = word_sequences();
    if (sequences != null)
      for (String w : sequences.followers(previous_word, false))
        if (!contains_ignore_case(results, w))
          results.add(w);
    return results;
  }

  /** The previous word might be capitalized because it started a sentence. */
  private List<String> predicted_followers(String previous_word)
  {
    if (_prediction_controller == null)
      return Collections.<String>emptyList();
    if (previous_word.equals(_followers_word))
      return _followers;
    List<String> followers = new ArrayList<String>();
    for (String variant : new String[] { previous_word,
      alternate_first_character(previous_word) })
      for (PredictionCandidate c : _prediction_controller.followers(variant))
        if (!followers.contains(c.text()))
          followers.add(c.text());
    _followers_word = previous_word;
    _followers = followers;
    return followers;
  }

  /** Find [typed_word] in the dictionary, ignoring case but not diacritics.
      Returns [null] if not found. */
  static String find_typed_word(Cdict dict, String typed_word)
  {
    String[] variants = { typed_word, alternate_first_character(typed_word),
      typed_word.toLowerCase(Locale.getDefault()) };
    for (String variant : variants)
    {
      Cdict.Result r = dict.find(variant);
      if (r.found)
      {
        // The result might be an alias to a word with different diacritics.
        String result = dict.word(r.index);
        if (result.equalsIgnoreCase(typed_word))
          return result;
      }
    }
    return null;
  }

  /** Find the most frequent word that differs from [word] by two adjacent
      letters being swapped. Returns its index or [-1] if there is none. */
  static int find_swapped_word(Cdict dict, String word)
  {
    int best = -1;
    int best_freq = -1;
    for (String swapped : swap_adjacent_letters(word))
      for (String variant : new String[] { swapped, alternate_first_character(swapped) })
      {
        Cdict.Result r = dict.find(variant);
        if (r.found && dict.freq(r.index) > best_freq)
        {
          best = r.index;
          best_freq = dict.freq(best);
        }
      }
    return best;
  }

  /** The first letter is made lowercase, as it might be swapped. */
  static List<String> swap_adjacent_letters(String word)
  {
    List<String> results = new ArrayList<String>();
    char[] c = word.toCharArray();
    c[0] = Character.toLowerCase(c[0]);
    for (int i = 0; i + 1 < c.length; i++)
    {
      char a = c[i], b = c[i + 1];
      if (a == b || !Character.isLetter(a) || !Character.isLetter(b))
        continue;
      c[i] = b;
      c[i + 1] = a;
      results.add(new String(c));
      c[i] = a;
      c[i + 1] = b;
    }
    return results;
  }

  static void prepend_personal_candidates(String[] candidates, boolean[] personal_candidates,
      String[] personal)
  {
    String[] merged = new String[candidates.length];
    boolean[] merged_personal = new boolean[candidates.length];
    int count = 0;
    for (int i = 0; i < personal.length && i < 2 && count < merged.length; i++)
      if (!already_in(candidates, candidates.length, personal[i])
          && !already_in(merged, count, personal[i]))
      {
        merged[count] = personal[i];
        merged_personal[count++] = true;
      }
    for (int i = 0; i < candidates.length && count < merged.length; i++)
      if (candidates[i] != null && !already_in(merged, count, candidates[i]))
        merged[count++] = candidates[i];
    System.arraycopy(merged, 0, candidates, 0, candidates.length);
    System.arraycopy(merged_personal, 0, personal_candidates, 0, candidates.length);
  }

  static void capitalize_results(String[] candidates)
  {
    for (int i = 0; i < candidates.length; i++)
      if (candidates[i] != null)
        candidates[i] = Utils.capitalize_string(candidates[i]);
  }

  public static void apply_candidate_case(String[] candidates,
      CandidateCase candidateCase)
  {
    if (candidateCase == CandidateCase.DEFAULT)
      return;
    for (int i = 0; i < candidates.length; i++)
    {
      String candidate = candidates[i];
      if (candidate == null)
        continue;
      if (candidateCase == CandidateCase.UPPER)
        candidates[i] = candidate.toUpperCase(Locale.ROOT);
      else if (candidate.length() > 0)
      {
        int first_end = candidate.offsetByCodePoints(0, 1);
        candidates[i] = candidate.substring(0, first_end).toUpperCase(Locale.ROOT)
          + candidate.substring(first_end).toLowerCase(Locale.ROOT);
      }
    }
  }

  static boolean already_in(String[] candidates, int count, String word)
  {
    for (int i = 0; i < count; i++)
      if (candidates[i] != null && candidates[i].equalsIgnoreCase(word))
        return true;
    return false;
  }

  static void place_typed_word_last(String[] candidates, String typed_word)
  {
    place_typed_word_last(candidates, null, typed_word);
  }

  static void place_typed_word_last(String[] candidates, boolean[] personal_candidates,
      String typed_word)
  {
    place_typed_word_last(candidates, personal_candidates, null, typed_word);
  }

  static void place_typed_word_last(String[] candidates, boolean[] personal_candidates,
      CandidateType[] candidate_types, String typed_word)
  {
    int matching_index = -1;
    int candidate_count = 0;
    for (int i = 0; i < candidates.length; i++)
    {
      if (candidates[i] != null)
      {
        candidate_count++;
        if (candidates[i].equalsIgnoreCase(typed_word))
          matching_index = i;
      }
    }
    if (matching_index == 0)
      return;
    if (matching_index == -1 && candidate_count < 2)
      return;
    if (matching_index >= 0)
    {
      String matching_word = candidates[matching_index];
      boolean matching_personal = personal_candidates != null
        && personal_candidates[matching_index];
      CandidateType matching_type = candidate_types == null ? null
        : candidate_types[matching_index];
      int last_index = candidate_count - 1;
      for (int i = matching_index; i < last_index; i++)
      {
        candidates[i] = candidates[i + 1];
        if (personal_candidates != null)
          personal_candidates[i] = personal_candidates[i + 1];
        if (candidate_types != null)
          candidate_types[i] = candidate_types[i + 1];
      }
      candidates[last_index] = matching_word;
      if (personal_candidates != null)
        personal_candidates[last_index] = matching_personal;
      if (candidate_types != null)
        candidate_types[last_index] = matching_type;
      return;
    }
    int last_index = Math.min(candidate_count, candidates.length - 1);
    candidates[last_index] = typed_word;
    if (personal_candidates != null)
      personal_candidates[last_index] = false;
    if (candidate_types != null)
      candidate_types[last_index] = CandidateType.COMPLETION;
  }

  static void place_exact_dictionary_result_first(String[] candidates,
      boolean[] personal_candidates, CandidateType[] candidate_types,
      String exact_dictionary_result)
  {
    int matching_index = -1;
    for (int i = 0; i < candidates.length; i++)
      if (candidates[i] != null
          && candidates[i].equalsIgnoreCase(exact_dictionary_result))
      {
        matching_index = i;
        break;
      }
    if (matching_index <= 0)
      return;
    String matching_word = candidates[matching_index];
    boolean matching_personal = personal_candidates[matching_index];
    CandidateType matching_type = candidate_types[matching_index];
    for (int i = matching_index; i > 0; i--)
    {
      candidates[i] = candidates[i - 1];
      personal_candidates[i] = personal_candidates[i - 1];
      candidate_types[i] = candidate_types[i - 1];
    }
    candidates[0] = matching_word;
    personal_candidates[0] = matching_personal;
    candidate_types[0] = matching_type;
  }

  public static String alternate_first_character(String word)
  {
    int first_char_end = word.offsetByCodePoints(0, 1);
    String first_char = word.substring(0, first_char_end);
    String rest = word.substring(first_char_end);
    return Character.isUpperCase(word.codePointAt(0))
      ? first_char.toLowerCase(Locale.getDefault()) + rest
      : Utils.capitalize_string(word);
  }

  static boolean should_lookup_alternate_case(long prefix_ptr)
  {
    return prefix_ptr == 0;
  }

  static int count_suggestions(String[] candidates)
  {
    int count = 0;
    for (int i = 0; i < candidates.length && candidates[i] != null; i++)
      count++;
    return count;
  }

  /** Removes a personal candidate from the active model and refreshes its view. */
  public boolean remove_personal_candidate(String candidate)
  {
    for (int i = 0; i < count; i++)
      if (personal_suggestions[i] && types[i] == CandidateType.COMPLETION
          && suggestions[i].equals(candidate))
      {
        for (int j = i; j < MAX_COUNT - 1; j++)
        {
          suggestions[j] = suggestions[j + 1];
          personal_suggestions[j] = personal_suggestions[j + 1];
          types[j] = types[j + 1];
        }
        suggestions[MAX_COUNT - 1] = null;
        personal_suggestions[MAX_COUNT - 1] = false;
        types[MAX_COUNT - 1] = CandidateType.COMPLETION;
        count = count_suggestions(suggestions);
        _callback.set_suggestions(this);
        return true;
      }
    return false;
  }

  String query_emoji(String word)
  {
    Cdict dict = _config.emoji_dictionary;
    // Disable emoji suggestion for short words
    if (dict == null || word.length() < 3)
      return null;
    Cdict.Result r = dict.find(word);
    if (r.found)
      return dict.word(r.index);
    int[] s = dict.suffixes(r, 1);
    if (s.length > 0)
      return dict.word(s[0]);
    return null;
  }

  /** Apply the same substitutions that were used when building the
      dictionaries to find word aliases. This catches missing diacritics for
      example. */
  static String apply_substitutions(String w)
  {
    StringBuilder b = new StringBuilder(w);
    int len = w.length();
    for (int i = 0; i < len; i++)
    {
      char r =
        ComposeKey.transform_char(ComposeKeyData.substitutions, b.charAt(i));
      if (r != 0) b.setCharAt(i, r);
    }
    return b.toString();
  }

  static final int[] NO_RESULTS = new int[0];

  public static interface Callback
  {
    public void set_suggestions(Suggestions suggestions);
  }
}
