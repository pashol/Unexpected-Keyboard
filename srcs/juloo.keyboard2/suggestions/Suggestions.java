package juloo.keyboard2.suggestions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import juloo.cdict.Cdict;
import juloo.keyboard2.Config;
import juloo.keyboard2.ComposeKey;
import juloo.keyboard2.ComposeKeyData;
import juloo.keyboard2.KeyboardData;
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
  /** Number of corrections to consider before ranking them. */
  static final int CORRECTIONS_TO_RANK = 20;
  /** Added to the frequency of corrections that replace a letter by a neighbor
      on the keyboard. On the same scales as above. Higher values hide words with
      a missing letter and completions, see [tools/typing_benchmark.sh]. */
  static final int NEIGHBOR_ADVANTAGE_RANKED = 15;
  static final int NEIGHBOR_ADVANTAGE = 1;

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
  /** The word before the previous word or [null]. */
  private String _before_previous_word = null;
  /** Result of [predicted_followers] for [_followers_word]. */
  private String _followers_word = null;
  private KeyboardData _keyboard = null;
  /** Computed from [_keyboard] when needed. */
  private KeyNeighbors _neighbors = null;
  private List<String> _followers = Collections.<String>emptyList();
  private CandidateCase _candidate_case = CandidateCase.DEFAULT;
  /** The languages being typed or [null] if there is only one. The dictionary of
      the most likely one is [_config.current_dictionary]. */
  private TypingLanguages _languages = null;
  private boolean _can_replace_typed_word = true;
  /** Number of letters from which a word that often follows the previous words
      is preferred to a complete word in an other language. */
  static final int MIN_EXPECTED_LENGTH = 3;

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

  /** Also suggest words in other languages. [null] to only use the current
      dictionary. */
  public void set_languages(TypingLanguages languages)
  {
    _languages = languages;
  }

  /** Update the language being typed from the words before the cursor. Returns
      whether it changed, in which case the current dictionary must be changed. */
  public boolean set_language_context(List<String> words)
  {
    return _languages != null && _languages.set_context(words);
  }

  /** Whether the best suggestion can be entered without being chosen by the
      user. Not when it might be in the wrong language. */
  public boolean can_replace_typed_word() { return _can_replace_typed_word; }

  /** The keyboard on which the words are typed, used to recognize typos. */
  public void set_keyboard(KeyboardData keyboard)
  {
    if (keyboard == _keyboard)
      return;
    _keyboard = keyboard;
    _neighbors = null;
  }

  /** Only for tests. */
  void set_neighbors(KeyNeighbors n) { _neighbors = n; }

  private KeyNeighbors neighbors()
  {
    if (_neighbors == null)
      _neighbors = (_keyboard == null) ? new KeyNeighbors()
        : KeyNeighbors.of_keyboard(_keyboard);
    return _neighbors;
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
    int preceding = preceding_words.size();
    String previous_word = (sentence_start || preceding == 0) ? null :
      preceding_words.get(preceding - 1);
    _before_previous_word = (previous_word == null || preceding < 2) ? null :
      preceding_words.get(preceding - 2);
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
    _can_replace_typed_word = true;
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
    Set<String> blocked = blocked_words();
    List<PredictionCandidate> allowed = new ArrayList<PredictionCandidate>();
    List<String> followers = (previous_word == null) ?
      Collections.<String>emptyList() : predicted_followers(previous_word);
    for (String w : followers)
      if (!blocked.contains(w))
        allowed.add(new PredictionCandidate(w, 0));
    for (PredictionCandidate c : predictions)
      if (!blocked.contains(c.text()) && !followers.contains(c.text()))
        allowed.add(c);
    predictions = allowed;
    if (sequences == null || previous_word == null)
      return predictions;
    List<PredictionCandidate> results = new ArrayList<PredictionCandidate>();
    List<String> texts = new ArrayList<String>();
    for (String w : learned_followers(previous_word))
      texts.add(w);
    for (PredictionCandidate c : predictions)
      if (!contains_ignore_case(texts, c.text()))
        texts.add(c.text());
    for (String w : sequences.followers(previous_word, false))
      if (!blocked.contains(w) && !contains_ignore_case(texts, w))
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
    // Words that often follow the previous words, in the current language.
    List<String> in_context = (previous_word == null) ?
      Collections.<String>emptyList() :
      longer_words(followers_of(previous_word), word);
    if (dict != null)
    {
      // [word] has no diacritics. Prefer the word as it was typed to not
      // replace "schön" by "schon".
      exact_main_dictionary_result =
        find_typed_word(dict, typed_word, blocked_words(dict));
      if (exact_main_dictionary_result != null)
        suggestions[i++] = exact_main_dictionary_result;
      Cdict.Result r_exact = dict.find(word);
      // Only one, "macht" is also an alias to "Macht" and "Mächt".
      String alias = first_not_in(words_at(dict, r_exact, blocked_words(dict)),
          suggestions, i);
      if (alias != null)
      {
        if (exact_main_dictionary_result == null)
          exact_main_dictionary_result = alias;
        suggestions[i++] = alias;
      }
      if (should_lookup_alternate_case(r_exact.prefix_ptr))
      {
        Cdict.Result r_alt = dict.find(alternate_first_character(word));
        String result = first_not_in(words_at(dict, r_alt, blocked_words(dict)),
            suggestions, i);
        if (result != null && i < MAX_COUNT)
          suggestions[i++] = result;
      }
      List<String> completions = find_completions(dict, word, previous_word);
      // Disable corrections for small words
      List<String> corrections = (word.length() < 3 || i + 1 >= MAX_COUNT) ?
        Collections.<String>emptyList() :
        find_corrections(dict, typed_word, word, i == 0);
      for (String result : merge_candidates(dict, typed_word, completions, corrections,
            learned_followers(previous_word)))
        if (i < MAX_COUNT && !already_in(suggestions, i, result))
          suggestions[i++] = result;
      if (_languages != null)
        exact_main_dictionary_result = add_other_languages(typed_word, word, i,
            exact_main_dictionary_result, in_context);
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
      // The user insisted on a word that has a different case in the dictionary.
      if (exact_main_dictionary_result != null
          && exact_main_dictionary_result.equalsIgnoreCase(typed_word)
          && UserDictionary.instance().contains_exactly(typed_word))
      {
        exact_main_dictionary_result = typed_word;
        set_personal_case(suggestions, personal_suggestions, typed_word);
      }
    }
    if (exact_main_dictionary_result != null
        && (!typed_word_is_personal
          || exact_main_dictionary_result.equalsIgnoreCase(typed_word)))
      place_exact_dictionary_result_first(suggestions, personal_suggestions, types,
          exact_main_dictionary_result);
    _can_replace_typed_word = _languages == null || dict == null
      || suggestions[0] == null || personal_suggestions[0]
      || suggestions[0].equalsIgnoreCase(typed_word)
      // Words that are complete in any language were handled above. Only
      // replacing what was typed requires knowing the language.
      || is_completion(word, suggestions[0])
      || is_right_language(dict, suggestions[0]);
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

  /** Mix the [count] first suggestions with words in the other languages,
      depending on how likely the languages are. Returns the new value for
      [exact], the word that was typed as it is in the current dictionary. */
  private String add_other_languages(String typed_word, String word, int count,
      String exact, List<String> in_context)
  {
    Cdict current = _config.current_dictionary;
    List<String> words = new ArrayList<String>();
    List<Double> scores = new ArrayList<Double>();
    for (int i = 0; i < count; i++)
    {
      words.add(suggestions[i]);
      scores.add(in_context.contains(suggestions[i]) ? Double.MAX_VALUE
          : (double)dictionary_frequency(current, suggestions[i]));
    }
    boolean first_char_upper = Character.isUpperCase(typed_word.codePointAt(0));
    // Short words of other languages are often the beginning of the expected
    // word, for example "nic" and "nicht".
    boolean expected = exact == null && count > 0
      && typed_word.length() >= MIN_EXPECTED_LENGTH
      && in_context.contains(suggestions[0]);
    for (int language : _languages.others())
    {
      Cdict dict = _languages.dict(language);
      boolean ruled_out = _languages.is_ruled_out(language);
      String match = find_typed_word(dict, typed_word, blocked_words(dict));
      // Names in an unlikely language are not worth changing the case.
      if (match != null && ruled_out && !first_char_upper
          && Character.isUpperCase(match.codePointAt(0)))
        match = null;
      if (match != null && !expected && (exact == null || !exact.equalsIgnoreCase(typed_word)
            || (match.equals(typed_word) && !ruled_out)))
        exact = match;
      int at = 0;
      for (String w : other_language_candidates(dict, typed_word, word, ruled_out))
      {
        if (contains_ignore_case(words, w))
          continue;
        double score = dictionary_frequency(dict, w) - _languages.penalty(language);
        while (at < words.size() && scores.get(at) >= score)
          at++;
        if (at >= MAX_COUNT)
          break;
        words.add(at, w);
        scores.add(at, score);
        at++;
      }
    }
    // Keep a valid word in any language.
    if (exact != null && exact.equalsIgnoreCase(typed_word))
    {
      for (int i = words.size() - 1; i >= 0; i--)
        if (words.get(i).equalsIgnoreCase(exact))
          words.remove(i);
      words.add(0, exact);
    }
    for (int i = 0; i < MAX_COUNT; i++)
      suggestions[i] = (i < words.size()) ? words.get(i) : null;
    return exact;
  }

  private List<String> other_language_candidates(Cdict dict, String typed_word,
      String word, boolean ruled_out)
  {
    List<String> results = new ArrayList<String>();
    List<String> aliases = words_at(dict, dict.find(word), blocked_words(dict));
    if (!aliases.isEmpty())
      results.add(aliases.get(0));
    // Searching for similar words is slow.
    List<String> corrections = (ruled_out || word.length() < 3) ?
      Collections.<String>emptyList() :
      find_corrections(dict, typed_word, word, aliases.isEmpty());
    results.addAll(merge_candidates(dict, typed_word,
          find_completions(dict, word, null), corrections,
          Collections.<String>emptyList()));
    return results;
  }

  /** Whether [result] is longer than [word] and starts with it. [word] has no
      diacritics. */
  static boolean is_completion(String word, String result)
  {
    return !longer_words(Collections.singletonList(result), word).isEmpty();
  }

  /** Whether [word] exists in the current language and in every other language
      that might be the one being typed. */
  private boolean is_right_language(Cdict dict, String word)
  {
    if (find_typed_word(dict, word) == null)
      return false;
    for (int language : _languages.others())
      if (!_languages.is_ruled_out(language)
          && find_typed_word(_languages.dict(language), word) == null)
        return false;
    return true;
  }

  /** Words that are similar to [word], the most likely first. [word] is
      [typed_word] without diacritics. */
  List<String> find_corrections(Cdict dict, String typed_word, String word,
      boolean search_swapped)
  {
    List<String> results = new ArrayList<String>();
    Set<String> blocked = blocked_words(dict);
    for (int index : dict.distance(word, 1,
          CORRECTIONS_TO_RANK + blocked_margin(blocked)))
    {
      String result = dict.word(index);
      if (!blocked.contains(result))
        results.add(result);
    }
    // Swapped letters are two editions, the distance search misses them.
    String result = search_swapped ? find_swapped_word(dict, word, blocked) : null;
    if (result != null && !results.contains(result))
      results.add(0, result);
    final Map<String, Integer> scores = new LinkedHashMap<String, Integer>();
    for (String r : results)
      scores.put(r, correction_score(dict, typed_word, r));
    Collections.sort(results, new Comparator<String>()
        {
          public int compare(String a, String b)
          { return scores.get(b).compareTo(scores.get(a)); }
        });
    return results.subList(0, Math.min(MAX_COUNT + 1, results.size()));
  }

  /** The frequency of [correction], higher if it's a likely typo. */
  int correction_score(Cdict dict, String typed_word, String correction)
  {
    int score = frequency(dict, correction);
    if (score >= 0 && neighbors().is_neighbor_typo(typed_word, correction))
      score += is_ranked(dict) ?
        NEIGHBOR_ADVANTAGE_RANKED : NEIGHBOR_ADVANTAGE;
    return score;
  }

  /** Completions come first unless a correction is much more frequent. Both
      lists stay in order. Completions that are [learned] are always first. */
  List<String> merge_candidates(Cdict dict, String typed_word,
      List<String> completions, List<String> corrections, List<String> learned)
  {
    int advantage = is_ranked(dict) ?
      COMPLETION_ADVANTAGE_RANKED : COMPLETION_ADVANTAGE;
    List<String> results = new ArrayList<String>();
    int next = 0;
    for (String completion : completions)
    {
      int score = frequency(dict, completion) + advantage;
      while (next < corrections.size() && !learned.contains(completion)
          && correction_score(dict, typed_word, corrections.get(next)) > score)
        results.add(corrections.get(next++));
      results.add(completion);
    }
    results.addAll(corrections.subList(next, corrections.size()));
    return results;
  }

  /** Whether the frequencies come from the predictions, which are only
      available for the current dictionary. */
  private boolean is_ranked(Cdict dict)
  {
    return _prediction_controller != null
      && (_languages == null || dict == _config.current_dictionary);
  }

  /** The predictions distinguish more frequencies than [Cdict.freq]. */
  int frequency(Cdict dict, String word)
  {
    if (is_ranked(dict))
      return _prediction_controller.word_frequency(word);
    return dictionary_frequency(dict, word);
  }

  /** Returns [-1] if [word] is not in the dictionary. */
  static int dictionary_frequency(Cdict dict, String word)
  {
    Cdict.Result r = dict.find(word);
    if (r.found)
      for (int i = r.index; i < r.index + r.range; i++)
        if (dict.word(i).equals(word))
          return dict.freq(i);
    return -1;
  }

  /** Words starting with [word], the most likely first. [word] has no
      diacritics. */
  List<String> find_completions(Cdict dict, String word, String previous_word)
  {
    boolean ranked = is_ranked(dict);
    final Map<String, Integer> scores = new LinkedHashMap<String, Integer>();
    Set<String> blocked = blocked_words(dict);
    // Nouns and names are capitalized in the dictionary.
    for (String prefix : new String[] { word, alternate_first_character(word) })
      for (int index : dict.suffixes(dict.find(prefix),
            (ranked ? COMPLETIONS_TO_RANK : MAX_COUNT) + blocked_margin(blocked)))
      {
        String result = dict.word(index);
        if (!scores.containsKey(result) && !result.equalsIgnoreCase(word)
            && !blocked.contains(result))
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
    if (sequences == null || previous_word == null)
      return Collections.<String>emptyList();
    List<String> results = sequences.followers(previous_word, true);
    results.removeAll(blocked_words());
    return results;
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
    results.removeAll(blocked_words());
    return results;
  }

  /** The words that follow the two previous words come first. A word might be
      capitalized because it started a sentence. */
  private List<String> predicted_followers(String previous_word)
  {
    if (_prediction_controller == null)
      return Collections.<String>emptyList();
    String before = _before_previous_word;
    String context = (before == null) ? previous_word : before + " " + previous_word;
    if (context.equals(_followers_word))
      return _followers;
    List<String> contexts = new ArrayList<String>();
    if (before != null)
    {
      contexts.add(context);
      contexts.add(alternate_first_character(before) + " " + previous_word);
    }
    contexts.add(previous_word);
    contexts.add(alternate_first_character(previous_word));
    Set<String> unique = new LinkedHashSet<String>();
    for (String c : contexts)
      for (PredictionCandidate f : _prediction_controller.followers(c))
        unique.add(f.text());
    List<String> followers = new ArrayList<String>(unique);
    _followers_word = context;
    _followers = followers;
    return followers;
  }

  /** Find [typed_word] in the dictionary, ignoring case but not diacritics.
      Returns [null] if not found. */
  static String find_typed_word(Cdict dict, String typed_word)
  {
    return find_typed_word(dict, typed_word, Collections.<String>emptySet());
  }

  static String find_typed_word(Cdict dict, String typed_word, Set<String> blocked)
  {
    String[] variants = { typed_word, alternate_first_character(typed_word),
      typed_word.toLowerCase(Locale.getDefault()) };
    for (String variant : variants)
    {
      String result = typed_match(
          words_at(dict, dict.find(variant), blocked), typed_word);
      if (result != null)
        return result;
    }
    return null;
  }

  /** Choose the word that was typed among [words], the most frequent first. The
      words might have a different case or different diacritics, "das" also finds
      "Das" and "zu" also finds "zü". Returns [null] if there is none. */
  static String typed_match(List<String> words, String typed_word)
  {
    if (words.contains(typed_word))
      return typed_word;
    for (String w : words)
      if (w.equalsIgnoreCase(typed_word))
        return w;
    return null;
  }

  /** The words found by [Cdict.find], the most frequent first. There are several
      when the query is an alias. */
  static List<String> words_at(final Cdict dict, Cdict.Result r, Set<String> blocked)
  {
    List<Integer> indexes = new ArrayList<Integer>();
    if (r.found)
      for (int i = r.index; i < r.index + r.range; i++)
        indexes.add(i);
    Collections.sort(indexes, new Comparator<Integer>()
        {
          public int compare(Integer a, Integer b)
          { return Integer.compare(dict.freq(b), dict.freq(a)); }
        });
    List<String> words = new ArrayList<String>();
    for (int i : indexes)
    {
      String w = dict.word(i);
      if (!blocked.contains(w))
        words.add(w);
    }
    return words;
  }

  /** Find the most frequent word that differs from [word] by two adjacent
      letters being swapped. Returns [null] if there is none. */
  static String find_swapped_word(Cdict dict, String word, Set<String> blocked)
  {
    String best = null;
    int best_freq = -1;
    for (String swapped : swap_adjacent_letters(word))
      for (String variant : new String[] { swapped, alternate_first_character(swapped) })
      {
        List<String> words = words_at(dict, dict.find(variant), blocked);
        if (words.isEmpty())
          continue;
        int freq = dictionary_frequency(dict, words.get(0));
        if (freq > best_freq)
        {
          best = words.get(0);
          best_freq = freq;
        }
      }
    return best;
  }

  /** The words of the current dictionary that the user blocked. */
  private Set<String> blocked_words()
  {
    BlockedWords b = BlockedWords.instance();
    return (b == null || _config == null) ? Collections.<String>emptySet() :
      b.of(_config.current_dictionary_name);
  }

  /** The words of [dict] that the user blocked. */
  private Set<String> blocked_words(Cdict dict)
  {
    BlockedWords b = BlockedWords.instance();
    String name = dictionary_name(dict);
    return (b == null || name == null) ? Collections.<String>emptySet() : b.of(name);
  }

  private String dictionary_name(Cdict dict)
  {
    if (_config == null || dict == _config.current_dictionary || _languages == null)
      return (_config == null) ? null : _config.current_dictionary_name;
    for (int language : _languages.others())
      if (_languages.dict(language) == dict)
        return _languages.names().get(language);
    return null;
  }

  /** The current dictionary and those of the other languages. */
  private List<Cdict> dictionaries()
  {
    List<Cdict> results = new ArrayList<Cdict>();
    if (_config != null && _config.current_dictionary != null)
      results.add(_config.current_dictionary);
    if (_languages != null)
      for (int language : _languages.others())
        results.add(_languages.dict(language));
    return results;
  }

  /** Whether [word] is in a dictionary with the same case and not blocked. */
  public boolean knows_exactly(String word)
  {
    for (Cdict dict : dictionaries())
    {
      if (dictionary_frequency(dict, word) >= 0
          && !blocked_words(dict).contains(word))
        return true;
      // The case used in the current language is preferred.
      if (find_typed_word(dict, word, blocked_words(dict)) != null)
        return false;
    }
    return false;
  }

  /** Whether [word] is in one of the dictionaries. */
  public boolean knows(String word)
  {
    for (Cdict dict : dictionaries())
      if (dict.find(word).found)
        return true;
    return false;
  }

  /** Number of additional words to query to make up for the blocked ones. */
  private static int blocked_margin(Set<String> blocked)
  {
    return Math.min(blocked.size(), COMPLETIONS_TO_RANK);
  }

  /** Don't suggest a word anymore. [candidate] is the text of a suggestion, which
      might have been capitalized. Returns the blocked word or [null] if it is
      not in the dictionaries. */
  public String block_candidate(String candidate, CandidateType type)
  {
    BlockedWords b = BlockedWords.instance();
    if (b == null || _config == null || _config.current_dictionary_name == null
        || candidate.length() == 0)
      return null;
    String blocked = null;
    for (Cdict dict : dictionaries())
      for (String variant : new String[] { candidate,
        alternate_first_character(candidate), candidate.toLowerCase(Locale.getDefault()) })
        if (!blocked_words(dict).contains(variant)
            && dictionary_frequency(dict, variant) >= 0)
        {
          // The same word might be suggested from several languages.
          if (b.set_blocked(dictionary_name(dict), variant, true) && blocked == null)
            blocked = variant;
          break;
        }
    // The next-word predictions know other words.
    if (blocked == null && type == CandidateType.NEXT_WORD
        && b.set_blocked(_config.current_dictionary_name, candidate, true))
      blocked = candidate;
    return blocked;
  }

  /** The first of [words] that is not in [candidates] or [null]. */
  private static String first_not_in(List<String> words, String[] candidates, int count)
  {
    for (String w : words)
      if (!already_in(candidates, count, w))
        return w;
    return null;
  }

  /** Show [word] with the case that the user chose. */
  static void set_personal_case(String[] candidates, boolean[] personal, String word)
  {
    for (int i = 0; i < candidates.length; i++)
      if (candidates[i] != null && candidates[i].equalsIgnoreCase(word)
          && !candidates[i].equals(word))
      {
        candidates[i] = word;
        personal[i] = true;
      }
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
