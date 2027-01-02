package juloo.keyboard2.prediction;

import java.util.Collections;
import java.util.List;

public interface PredictionEngine extends AutoCloseable
{
  List<PredictionCandidate> predict(PredictionRequest request);

  /** How frequent a word is, from 0 to 255. Returns [-1] if it is unknown. */
  default int word_frequency(String word) { return -1; }

  /** Words that are known to follow [word], the most likely first. [word] can
      also be two words separated by a space. */
  default List<PredictionCandidate> followers(String word)
  { return Collections.<PredictionCandidate>emptyList(); }

  void reset_session();
  void close();
}
