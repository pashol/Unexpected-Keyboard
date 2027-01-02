package juloo.keyboard2.suggestions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import juloo.cdict.Cdict;

/** Guess which of several languages is being typed by looking up the words
    before the cursor in their dictionaries. Doesn't know about any language in
    particular, it only compares how frequent the words are in each dictionary.

    The guess only depends on the text before the cursor and on the language that
    was in use before, there is nothing to undo when the text is changed. */
public final class TypingLanguages
{
  /** Number of words before the cursor to consider. */
  public static final int CONTEXT_WORDS = 8;
  /* The constants below are on the scale of [Cdict.freq], which ranges from 0
      to 15. They were chosen with [TypingLanguagesBenchmarkTest]. */
  /** Frequency of the words that are not in a dictionary. */
  static final int UNKNOWN_FREQUENCY = -4;
  /** How much a single word can say. Lower than [SWITCH] so that a foreign word
      doesn't change the language. */
  static final int MAX_EVIDENCE = 8;
  /** Older words say less about the current word. */
  static final double DECAY = 0.9;
  /** Advantage needed by an other language to replace the current one. */
  static final double SWITCH = 9;
  /** Advantage needed by the current language to rule out an other one. */
  static final double CLEAR = 5;
  /** Penalty for the suggestions in the other languages when nothing is known
      about the text. */
  static final double PREFERENCE = 1;
  static final double MAX_PENALTY = 12;

  /** Look up words in a dictionary. */
  static interface Lexicon
  {
    /** From 0 to 15 or negative if the word is unknown. */
    public int frequency(String word);
  }

  private final List<String> _names;
  private final List<Cdict> _dicts = new ArrayList<Cdict>();
  private final List<Lexicon> _lexicons;
  private final double[] _scores;
  private List<String> _context = Collections.<String>emptyList();
  private int _current;
  /** Whether the user chose the current language. */
  private boolean _chosen = false;

  /** [dicts] are indexed by name and must contain [current]. */
  public TypingLanguages(Map<String, Cdict> dicts, String current)
  {
    this(new ArrayList<String>(dicts.keySet()), new ArrayList<Lexicon>(), current);
    for (final Cdict dict : dicts.values())
    {
      _dicts.add(dict);
      _lexicons.add(new Lexicon()
          {
            public int frequency(String word)
            {
              String found = Suggestions.find_typed_word(dict, word);
              return (found == null) ? -1
                : Suggestions.dictionary_frequency(dict, found);
            }
          });
    }
  }

  /** Only for tests. */
  TypingLanguages(List<String> names, List<Lexicon> lexicons, String current)
  {
    _names = names;
    _lexicons = lexicons;
    _scores = new double[names.size()];
    _current = names.indexOf(current);
  }

  public List<String> names() { return _names; }

  /** Name of the dictionary for the language that is most likely typed. */
  public String current() { return _names.get(_current); }

  /** Use the language chosen by the user, whatever is typed. */
  public void choose(String name)
  {
    _current = _names.indexOf(name);
    _chosen = true;
  }

  Cdict dict(int i) { return _dicts.get(i); }

  /** The other languages, the most likely first. */
  List<Integer> others()
  {
    List<Integer> results = new ArrayList<Integer>();
    for (int i = 0; i < _names.size(); i++)
    {
      if (i == _current)
        continue;
      int at = 0;
      while (at < results.size() && _scores[results.get(at)] >= _scores[i])
        at++;
      results.add(at, i);
    }
    return results;
  }

  /** Update the guess. [words] are the complete words before the cursor, the
      last one is the closest. Returns whether the current language changed. */
  public boolean set_context(List<String> words)
  {
    if (words.equals(_context))
      return false;
    _context = words;
    for (int i = 0; i < _scores.length; i++)
      _scores[i] = 0;
    int[] freqs = new int[_scores.length];
    for (String word : words)
    {
      int best = -1;
      for (int i = 0; i < freqs.length; i++)
      {
        freqs[i] = _lexicons.get(i).frequency(word);
        best = Math.max(best, freqs[i]);
      }
      if (best < 0) // Names and typos say nothing.
        continue;
      for (int i = 0; i < freqs.length; i++)
      {
        int freq = (freqs[i] < 0) ? UNKNOWN_FREQUENCY : freqs[i];
        _scores[i] = _scores[i] * DECAY - Math.min(best - freq, MAX_EVIDENCE);
      }
    }
    int likely = _current;
    for (int i = 0; i < _scores.length; i++)
      if (_scores[i] > _scores[likely])
        likely = i;
    if (_chosen || _scores[likely] - _scores[_current] < SWITCH)
      return false;
    _current = likely;
    return true;
  }

  /** Whether the text is clearly not in the language [i]. */
  boolean is_ruled_out(int i)
  {
    return _chosen || _scores[_current] - _scores[i] >= CLEAR;
  }

  /** How much more frequent a word in the language [i] must be to come before a
      word in the current language. Might be negative. */
  double penalty(int i)
  {
    double p = PREFERENCE + _scores[_current] - _scores[i];
    return Math.max(_chosen ? CLEAR : -MAX_PENALTY, Math.min(p, MAX_PENALTY));
  }
}
