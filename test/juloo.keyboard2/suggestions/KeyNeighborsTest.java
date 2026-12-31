package juloo.keyboard2.suggestions;

import java.util.Collections;
import java.util.List;
import juloo.keyboard2.prediction.PredictionEngine;
import juloo.keyboard2.prediction.PredictionEngineController;
import org.junit.Test;
import static org.junit.Assert.*;

public class KeyNeighborsTest
{
  static KeyNeighbors qwertz()
  {
    String[] rows = { "qwertzuiop", "asdfghjkl", "yxcvbnm" };
    float[] shifts = { 0.f, 0.5f, 1.5f };
    KeyNeighbors n = new KeyNeighbors();
    for (int y = 0; y < rows.length; y++)
      for (int x = 0; x < rows[y].length(); x++)
        n.add(rows[y].charAt(x), x + shifts[y], y);
    return n;
  }

  @Test
  public void neighbors_depend_on_the_position_of_the_keys()
  {
    KeyNeighbors n = qwertz();
    assertTrue(n.are_neighbors('m', 'n'));
    assertTrue(n.are_neighbors('T', 'z')); // Not on QWERTY
    assertTrue(n.are_neighbors('a', 'q'));
    assertTrue(n.are_neighbors('a', 'w'));
    assertFalse(n.are_neighbors('a', 'e'));
    assertFalse(n.are_neighbors('e', 't'));
    assertFalse(n.are_neighbors('q', 'y'));
    assertFalse(n.are_neighbors('a', 'a'));
    assertFalse(n.are_neighbors('a', '1'));
  }

  @Test
  public void recognizes_a_single_replaced_letter()
  {
    KeyNeighbors n = qwertz();
    assertTrue(n.is_neighbor_typo("nivht", "nicht"));
    assertTrue(n.is_neighbor_typo("hsus", "Haus"));
    assertTrue(n.is_neighbor_typo("schin", "schön")); // "ö" is typed on "o"
    assertFalse(n.is_neighbor_typo("nipht", "nicht"));
    assertFalse(n.is_neighbor_typo("nivjt", "nicht"));
    assertFalse(n.is_neighbor_typo("nicht", "nicht"));
    assertFalse(n.is_neighbor_typo("niht", "nicht"));
    assertFalse(new KeyNeighbors().is_neighbor_typo("nivht", "nicht"));
  }

  @Test
  public void neighbors_only_matter_between_words_of_similar_frequency()
  {
    PredictionEngine engine = new PredictionEngine()
    {
      public void close() {}
      public void reset_session() {}
      public List<juloo.keyboard2.prediction.PredictionCandidate> predict(
          juloo.keyboard2.prediction.PredictionRequest r) { return Collections.emptyList(); }
      @Override public int word_frequency(String word)
      { return word.equals("Hand") ? 110 : word.equals("und") ? 200 : 100; }
    };
    Suggestions s = new Suggestions(null, null,
        new PredictionEngineController(true, engine, engine));
    int far = s.correction_score(null, "hsnd", "Hand");
    s.set_neighbors(qwertz());
    assertTrue(s.correction_score(null, "hsnd", "Hand") > far);
    assertTrue(s.correction_score(null, "hsnd", "Hand")
        < s.correction_score(null, "hsnd", "und"));
  }
}
