package juloo.keyboard2.prediction;

import com.android.inputmethod.latin.BinaryDictionary;
import com.android.inputmethod.latin.DicTraverseSession;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import juloo.keyboard2.Logs;

public final class LatinimeDictionary implements PredictionEngine
{
  private static final int FORMAT_VERSION = 202;
  private static final int MAX_WORD_LENGTH = 48;
  private static final int NATIVE_MAX_RESULTS = 18;
  /** Followers that all have at least this probability are already in order, see
      [combined_source] in [tools/prediction/build_language_pack.py]. */
  private static final int ORDERED_PROBABILITY = 240;
  private static final int[] VALIDATION_WORD = { 'a' };
  private static CloseObserver _close_observer;

  private final NativeDecoderLifecycle _lifecycle = new NativeDecoderLifecycle();
  private final long _dictionary;
  private final DicTraverseSession _session;

  private LatinimeDictionary(File file, long dictionary)
  {
    _dictionary = dictionary;
    _session = new DicTraverseSession("en", dictionary, file.length());
  }

  public static LatinimeDictionary open(File file) throws IOException
  {
    try
    {
      if (!file.isFile() || file.length() == 0)
        throw new IOException("Dictionary file is missing or empty");
      long dictionary = BinaryDictionary.open(file.getAbsolutePath(), file.length());
      if (dictionary == 0)
        throw new IOException("Unable to open dictionary");
      if (BinaryDictionary.format_version(dictionary) != FORMAT_VERSION
          || BinaryDictionary.is_corrupted(dictionary))
      {
        close_dictionary(dictionary);
        throw new IOException("Dictionary is not a valid format-202 dictionary");
      }
      DicTraverseSession session = new DicTraverseSession("en", dictionary, file.length());
      try
      {
        // Traverse a fixed context so the native decoder marks malformed trie buffers.
        BinaryDictionary.get_suggestions(dictionary, session.native_session(),
            new int[][] { VALIDATION_WORD }, 1, new int[1],
            new int[NATIVE_MAX_RESULTS * MAX_WORD_LENGTH], new int[NATIVE_MAX_RESULTS]);
      }
      finally
      {
        session.close();
      }
      if (BinaryDictionary.is_corrupted(dictionary))
      {
        close_dictionary(dictionary);
        throw new IOException("Dictionary is not a valid format-202 dictionary");
      }
      Logs.debug("NextWord: dictionary open=success");
      return new LatinimeDictionary(file, dictionary);
    }
    catch (IOException | RuntimeException e)
    {
      Logs.debug("NextWord: dictionary open=failure");
      throw e;
    }
  }

  interface CloseObserver
  {
    void dictionary_closed();
  }

  static void set_close_observer(CloseObserver observer)
  {
    _close_observer = observer;
  }

  private static void close_dictionary(long dictionary)
  {
    BinaryDictionary.close(dictionary);
    if (_close_observer != null)
      _close_observer.dictionary_closed();
  }

  public List<PredictionCandidate> next_words(List<String> preceding_words, int max_candidates)
  {
    if (!_lifecycle.is_open())
      throw new IllegalStateException("Dictionary is closed");
    if (max_candidates <= 0)
      throw new IllegalArgumentException("max_candidates");
    int result_count = Math.min(max_candidates, NATIVE_MAX_RESULTS);
    int[] count = new int[1];
    int[] code_points = new int[NATIVE_MAX_RESULTS * MAX_WORD_LENGTH];
    int[] scores = new int[NATIVE_MAX_RESULTS];
    BinaryDictionary.get_suggestions(_dictionary, _session.native_session(),
        code_points(preceding_words), result_count, count, code_points, scores);
    ArrayList<PredictionCandidate> results = new ArrayList<PredictionCandidate>();
    for (int i = 0; i < Math.min(count[0], result_count); ++i)
    {
      int start = i * MAX_WORD_LENGTH;
      int length = 0;
      while (length < MAX_WORD_LENGTH && code_points[start + length] != 0)
        ++length;
      if (length > 0)
        results.add(new PredictionCandidate(new String(code_points, start, length), scores[i]));
    }
    sort_by_score(results);
    Logs.debug("NextWord: dictionary resultCount=" + results.size());
    return results;
  }

  @Override public List<PredictionCandidate> predict(PredictionRequest request)
  {
    return next_words(request.preceding_words(), request.max_candidates());
  }

  @Override public int word_frequency(String word)
  {
    if (!_lifecycle.is_open())
      throw new IllegalStateException("Dictionary is closed");
    int[] code_points = code_points(word);
    if (code_points.length == 0 || code_points.length > MAX_WORD_LENGTH)
      return -1;
    return BinaryDictionary.probability(_dictionary, code_points);
  }

  @Override public List<PredictionCandidate> followers(String word)
  {
    ArrayList<PredictionCandidate> results = new ArrayList<PredictionCandidate>();
    if (word_frequency(word) < 0)
      return results;
    ArrayList<int[]> targets = new ArrayList<int[]>();
    ArrayList<int[]> probabilities = new ArrayList<int[]>();
    BinaryDictionary.followers(_dictionary, code_points(word), targets, probabilities);
    boolean ordered = true;
    for (int i = 0; i < targets.size(); ++i)
      if (targets.get(i).length > 0)
      {
        int probability = probabilities.get(i)[0];
        ordered = ordered && probability >= ORDERED_PROBABILITY;
        results.add(new PredictionCandidate(
              new String(targets.get(i), 0, targets.get(i).length), probability));
      }
    if (!ordered)
      sort_by_score(results);
    return results;
  }

  private static void sort_by_score(List<PredictionCandidate> candidates)
  {
    Collections.sort(candidates, new Comparator<PredictionCandidate>()
    {
      public int compare(PredictionCandidate left, PredictionCandidate right)
      {
        return Float.compare(right.score(), left.score());
      }
    });
  }

  @Override public void reset_session()
  {
    // The native dictionary and traversal session are immutable between requests.
  }

  @Override public void close()
  {
    if (_lifecycle.is_open())
    {
      _lifecycle.close();
      _session.close();
      close_dictionary(_dictionary);
    }
  }

  static int[][] code_points(List<String> words)
  {
    int size = Math.min(3, words.size());
    int[][] result = new int[size][];
    for (int i = 0; i < size; ++i)
      result[i] = code_points(words.get(words.size() - 1 - i));
    return result;
  }

  private static int[] code_points(String word)
  {
    int[] result = new int[word.codePointCount(0, word.length())];
    for (int offset = 0, index = 0; offset < word.length(); ++index)
    {
      int code_point = word.codePointAt(offset);
      result[index] = code_point;
      offset += Character.charCount(code_point);
    }
    return result;
  }
}
