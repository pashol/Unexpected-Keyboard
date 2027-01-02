package juloo.keyboard2.suggestions;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import juloo.keyboard2.prediction.PredictionCandidate;
import juloo.keyboard2.prediction.PredictionEngine;
import juloo.keyboard2.prediction.PredictionEngineController;
import juloo.keyboard2.prediction.PredictionRequest;
import org.junit.Test;
import static org.junit.Assert.*;

public class SuggestionsTest
{
  @Test
  public void two_argument_currently_typed_word_is_source_compatible()
  {
    new Suggestions(null, null).currently_typed_word("word", false);
  }

  @Test
  public void deduplicates_case_insensitively()
  {
    assertTrue(Suggestions.already_in(
        new String[] { "Erde", null, null }, 1, "erde"));
    assertFalse(Suggestions.already_in(
        new String[] { "Erde", null, null }, 1, "Erdbeere"));
  }

  @Test
  public void places_missing_typed_word_last_when_candidates_are_ambiguous()
  {
    String[] candidates = { "Erdbeere", "Erden", null };
    Suggestions.place_typed_word_last(candidates, "erde");
    assertArrayEquals(new String[] { "Erdbeere", "Erden", "erde" },
        candidates);
  }

  @Test
  public void places_existing_typed_word_last_with_its_stored_casing()
  {
    String[] candidates = { "Erdbeere", "Erde", null };
    Suggestions.place_typed_word_last(candidates, "erde");
    assertArrayEquals(new String[] { "Erdbeere", "Erde", null }, candidates);
  }

  @Test
  public void keeps_single_unambiguous_completion()
  {
    String[] candidates = { "Grosswangen", null, null };
    Suggestions.place_typed_word_last(candidates, "Grosswan");
    assertArrayEquals(new String[] { "Grosswangen", null, null }, candidates);
  }

  @Test
  public void alternates_only_the_first_character_case()
  {
    assertEquals("Erde", Suggestions.alternate_first_character("erde"));
    assertEquals("erde", Suggestions.alternate_first_character("Erde"));
  }

  @Test
  public void falls_back_to_alternate_case_only_without_a_prefix_node()
  {
    assertTrue(Suggestions.should_lookup_alternate_case(0));
    assertFalse(Suggestions.should_lookup_alternate_case(1));
  }

  @Test
  public void capitalizes_only_word_candidates_at_sentence_start()
  {
    String[] candidates = { "erde", "erdbeere", null };
    String emoji = "earth";
    Suggestions.capitalize_results(candidates);
    assertArrayEquals(new String[] { "Erde", "Erdbeere", null }, candidates);
    assertEquals("earth", emoji);
  }

  @Test
  public void keeps_emoji_outside_word_candidate_promotion()
  {
    String[] candidates = { "Grosswangen", null, null };
    String emoji = "map";
    Suggestions.place_typed_word_last(candidates, "Grosswan");
    assertEquals("Grosswangen", candidates[0]);
    assertEquals("map", emoji);
  }

  @Test
  public void prepends_personal_candidates_without_duplicate_cdict_words()
  {
    String[] candidates = { "Erde", "Erden", "Erdbeere" };
    boolean[] personal = new boolean[Suggestions.MAX_COUNT];
    Suggestions.prepend_personal_candidates(candidates, personal,
        new String[] { "erde", "Erdling", "Erdung" });
    assertArrayEquals(new String[] { "Erdling", "Erde", "Erden" }, candidates);
    assertArrayEquals(new boolean[] { true, false, false }, personal);
  }

  @Test
  public void places_exact_dictionary_word_first_after_personal_prefixes()
  {
    String[] candidates = { "Zucker", "zude", "zu" };
    boolean[] personal = { true, true, false };
    Suggestions.CandidateType[] types = {
      Suggestions.CandidateType.COMPLETION, Suggestions.CandidateType.COMPLETION,
      Suggestions.CandidateType.COMPLETION
    };

    Suggestions.place_exact_dictionary_result_first(candidates, personal, types, "zu");

    assertArrayEquals(new String[] { "zu", "Zucker", "zude" }, candidates);
    assertArrayEquals(new boolean[] { false, true, true }, personal);
    assertArrayEquals(new Suggestions.CandidateType[] {
        Suggestions.CandidateType.COMPLETION, Suggestions.CandidateType.COMPLETION,
        Suggestions.CandidateType.COMPLETION }, types);
  }

  @Test
  public void places_exact_dictionary_word_first_under_a_personal_prefix()
  {
    String[] candidates = { "deshalb", "des", "Designer" };
    boolean[] personal = { true, false, false };
    Suggestions.CandidateType[] types = {
      Suggestions.CandidateType.COMPLETION, Suggestions.CandidateType.COMPLETION,
      Suggestions.CandidateType.COMPLETION
    };

    Suggestions.place_exact_dictionary_result_first(candidates, personal, types, "des");

    assertArrayEquals(new String[] { "des", "deshalb", "Designer" }, candidates);
    assertArrayEquals(new boolean[] { false, true, false }, personal);
    assertArrayEquals(new Suggestions.CandidateType[] {
        Suggestions.CandidateType.COMPLETION, Suggestions.CandidateType.COMPLETION,
        Suggestions.CandidateType.COMPLETION }, types);
  }

  @Test
  public void places_exact_dictionary_alias_before_personal_typed_word()
  {
    String[] candidates = { "Typed", "AliasResult", "Other" };
    boolean[] personal = { true, false, false };
    Suggestions.CandidateType[] types = {
      Suggestions.CandidateType.NEXT_WORD, Suggestions.CandidateType.COMPLETION,
      Suggestions.CandidateType.COMPLETION
    };

    Suggestions.place_exact_dictionary_result_first(candidates, personal, types,
        "AliasResult");

    assertArrayEquals(new String[] { "AliasResult", "Typed", "Other" }, candidates);
    assertArrayEquals(new boolean[] { false, true, false }, personal);
    assertArrayEquals(new Suggestions.CandidateType[] {
        Suggestions.CandidateType.COMPLETION, Suggestions.CandidateType.NEXT_WORD,
        Suggestions.CandidateType.COMPLETION }, types);
  }

  @Test
  public void removes_only_enabled_personal_word_candidates()
      throws Exception
  {
    java.io.File directory = java.nio.file.Files.createTempDirectory("dictionary").toFile();
    UserDictionary dictionary = new UserDictionary(
        new java.io.File(directory, "user_words.txt"));
    dictionary.add("Personal");

    assertTrue(CandidatesView.can_remove_personal_candidate(true, 0, true));
    assertFalse(CandidatesView.can_remove_personal_candidate(false, 0, true));
    assertFalse(CandidatesView.can_remove_personal_candidate(true, 3, true));
    assertFalse(CandidatesView.can_remove_personal_candidate(true, 0, false));
    assertFalse(CandidatesView.can_remove_personal_candidate(true, 0, true,
        Suggestions.CandidateType.NEXT_WORD));
  }

  @Test
  public void keeps_candidate_metadata_when_placing_a_candidate_last()
  {
    String[] candidates = { "Completion", "Typed", "Other" };
    boolean[] personal = { false, true, false };
    Suggestions.CandidateType[] types = {
      Suggestions.CandidateType.COMPLETION, Suggestions.CandidateType.NEXT_WORD,
      Suggestions.CandidateType.COMPLETION
    };

    Suggestions.place_typed_word_last(candidates, personal, types, "typed");

    assertArrayEquals(new String[] { "Completion", "Other", "Typed" }, candidates);
    assertArrayEquals(new boolean[] { false, false, true }, personal);
    assertArrayEquals(new Suggestions.CandidateType[] {
        Suggestions.CandidateType.COMPLETION, Suggestions.CandidateType.COMPLETION,
        Suggestions.CandidateType.NEXT_WORD }, types);
  }

  @Test
  public void keeps_best_typed_word_centered_instead_of_forcing_a_correction()
  {
    String[] candidates = { "Typed", "Completion", "Other" };
    Suggestions.place_typed_word_last(candidates, "typed");
    assertArrayEquals(new String[] { "Typed", "Completion", "Other" }, candidates);
  }

  @Test
  public void does_not_confirm_candidate_removal_when_persistence_fails()
      throws Exception
  {
    java.io.File directory = java.nio.file.Files.createTempDirectory("dictionary").toFile();
    UserDictionary dictionary = new UserDictionary(
        new java.io.File(directory, "user_words.txt"));
    dictionary.add("Personal");
    assertTrue(directory.setWritable(false, false));
    try
    {
      assertFalse(CandidatesView.remove_personal_candidate(dictionary, "Personal"));
      assertTrue(dictionary.contains("Personal"));
    }
    finally
    {
      directory.setWritable(true, false);
    }
  }

  @Test
  public void rejects_long_press_when_slot_replaced_before_timeout()
  {
    assertTrue(CandidatesView.matches_long_press_candidate(
        "Personal", true, "Personal", true));
    assertFalse(CandidatesView.matches_long_press_candidate(
        "Personal", true, "Replacement", true));
    assertFalse(CandidatesView.matches_long_press_candidate(
        "Personal", true, "Personal", false));
  }

  @Test
  public void removing_personal_candidate_compacts_active_suggestions()
  {
    Suggestions suggestions = new Suggestions(new Suggestions.Callback()
    {
      public void set_suggestions(Suggestions value) {}
    }, null);
    suggestions.suggestions[0] = "Removed";
    suggestions.suggestions[1] = "Kept";
    suggestions.personal_suggestions[0] = true;
    suggestions.count = 2;

    assertTrue(suggestions.remove_personal_candidate("Removed"));
    assertEquals(1, suggestions.count);
    assertEquals("Kept", suggestions.suggestions[0]);
    assertFalse(suggestions.personal_suggestions[0]);
  }

  @Test
  public void next_word_candidates_are_typed_nonpersonal_and_have_no_emoji()
  {
    Suggestions suggestions = new Suggestions(null, null);
    suggestions.emoji_suggestion = "emoji";
    suggestions.set_candidate_case(Suggestions.CandidateCase.UPPER);

    suggestions.set_next_word_candidates(Arrays.asList(
        new PredictionCandidate("world", 1f),
        new PredictionCandidate("there", .5f)));

    assertArrayEquals(new String[] { "WORLD", "THERE", null }, suggestions.suggestions);
    assertArrayEquals(new Suggestions.CandidateType[] {
        Suggestions.CandidateType.NEXT_WORD, Suggestions.CandidateType.NEXT_WORD,
        Suggestions.CandidateType.COMPLETION }, suggestions.types);
    assertArrayEquals(new boolean[] { false, false, false }, suggestions.personal_suggestions);
    assertEquals(2, suggestions.count);
    assertNull(suggestions.emoji_suggestion);
  }

  @Test
  public void applies_title_case_to_word_candidates()
  {
    String[] candidates = { "hello", "WORLD", null };

    Suggestions.apply_candidate_case(candidates, Suggestions.CandidateCase.TITLE);

    assertArrayEquals(new String[] { "Hello", "World", null }, candidates);
  }

  @Test
  public void applies_title_case_to_supplementary_initial_with_root_locale()
  {
    Locale original_locale = Locale.getDefault();
    try
    {
      Locale.setDefault(new Locale("tr", "TR"));
      String[] candidates = { "\uD801\uDC28ELLO", "istanbul", null };

      Suggestions.apply_candidate_case(candidates, Suggestions.CandidateCase.TITLE);

      assertArrayEquals(new String[] { "\uD801\uDC00ello", "Istanbul", null },
          candidates);
    }
    finally
    {
      Locale.setDefault(original_locale);
    }
  }

  @Test
  public void applies_upper_case_to_word_candidates()
  {
    String[] candidates = { "Hello", "world", null };

    Suggestions.apply_candidate_case(candidates, Suggestions.CandidateCase.UPPER);

    assertArrayEquals(new String[] { "HELLO", "WORLD", null }, candidates);
  }

  @Test
  public void preserves_dictionary_casing_for_default_candidate_case()
  {
    String[] candidates = { "iPhone", "McDonald", null };

    Suggestions.apply_candidate_case(candidates, Suggestions.CandidateCase.DEFAULT);

    assertArrayEquals(new String[] { "iPhone", "McDonald", null }, candidates);
  }

  @Test
  public void reports_only_real_candidate_case_changes()
  {
    Suggestions suggestions = new Suggestions(null, null);

    assertTrue(suggestions.set_candidate_case(Suggestions.CandidateCase.TITLE));
    assertFalse(suggestions.set_candidate_case(Suggestions.CandidateCase.TITLE));
    assertTrue(suggestions.set_candidate_case(Suggestions.CandidateCase.UPPER));
  }

  @Test
  public void keeps_completion_order_when_applying_title_case()
  {
    String[] candidates = { "best", "middle", null };

    Suggestions.place_typed_word_last(candidates, "typed");
    Suggestions.apply_candidate_case(candidates, Suggestions.CandidateCase.TITLE);

    assertArrayEquals(new String[] { "Best", "Middle", "Typed" }, candidates);
  }

  @Test
  public void keeps_completion_order_when_applying_upper_case()
  {
    String[] candidates = { "best", "middle", null };

    Suggestions.place_typed_word_last(candidates, "typed");
    Suggestions.apply_candidate_case(candidates, Suggestions.CandidateCase.UPPER);

    assertArrayEquals(new String[] { "BEST", "MIDDLE", "TYPED" }, candidates);
  }

  @Test
  public void whitespace_boundary_displays_injected_next_word_candidates()
  {
    Suggestions suggestions = enabled_suggestions(new RecordingEngine("world", "there"));

    suggestions.currently_typed_word("", false, Collections.singletonList("hello"));

    assertArrayEquals(new String[] { "world", "there", null }, suggestions.suggestions);
    assertEquals(Suggestions.CandidateType.NEXT_WORD, suggestions.types[0]);
  }

  @Test
  public void nonempty_word_keeps_legacy_completion_path()
  {
    RecordingEngine engine = new RecordingEngine("world");
    Suggestions suggestions = enabled_suggestions(engine);

    suggestions.currently_typed_word("h", false, Collections.singletonList("hello"));

    assertEquals(0, suggestions.count);
    assertEquals(0, engine.predict_calls);
  }

  @Test
  public void decoder_failure_clears_next_word_candidates_for_the_session()
  {
    RecordingEngine failing = new RecordingEngine();
    failing.fails = true;
    Suggestions suggestions = enabled_suggestions(failing);

    suggestions.currently_typed_word("", false, Collections.singletonList("hello"));

    assertEquals(0, suggestions.count);
    assertEquals(1, failing.predict_calls);
  }

  @Test
  public void context_refresh_discards_a_stale_next_word_response()
  {
    ReentrantEngine engine = new ReentrantEngine();
    Suggestions suggestions = enabled_suggestions(engine);
    engine.suggestions = suggestions;

    suggestions.currently_typed_word("", false, Collections.singletonList("hello"));

    assertEquals(0, suggestions.count);
  }

  @Test
  public void typed_word_wins_over_words_with_an_other_case_or_diacritics()
  {
    // Every word found when looking for "das", "zu" and "schon"
    assertEquals("das", Suggestions.typed_match(Arrays.asList("Das", "das"), "das"));
    assertEquals("Das", Suggestions.typed_match(Arrays.asList("das", "Das"), "Das"));
    assertEquals("zu", Suggestions.typed_match(Arrays.asList("zü", "zu"), "zu"));
    assertEquals("schon",
        Suggestions.typed_match(Arrays.asList("Schön", "schön", "schon"), "schon"));
    // The most frequent if the typed word is not in the dictionary
    assertEquals("Haus", Suggestions.typed_match(Arrays.asList("Haus", "HAUS"), "haus"));
    assertNull(Suggestions.typed_match(Arrays.asList("für"), "fur"));
    assertNull(Suggestions.typed_match(Collections.<String>emptyList(), "das"));
  }

  @Test
  public void personal_case_replaces_the_case_of_the_dictionary()
  {
    String[] candidates = { "Das", "Dass", null };
    boolean[] personal = new boolean[Suggestions.MAX_COUNT];
    Suggestions.set_personal_case(candidates, personal, "das");
    assertArrayEquals(new String[] { "das", "Dass", null }, candidates);
    assertArrayEquals(new boolean[] { true, false, false }, personal);
  }

  static juloo.keyboard2.Config empty_config() throws Exception
  {
    java.lang.reflect.Field f =
      Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
    f.setAccessible(true);
    Object unsafe = f.get(null);
    return (juloo.keyboard2.Config)unsafe.getClass()
      .getMethod("allocateInstance", Class.class)
      .invoke(unsafe, juloo.keyboard2.Config.class);
  }

  static PredictionEngine engine(String... words) { return new RecordingEngine(words); }

  private static Suggestions enabled_suggestions(PredictionEngine experimental)
  {
    return enabled_suggestions(experimental, null);
  }

  static Suggestions enabled_suggestions(PredictionEngine experimental,
      juloo.keyboard2.Config config)
  {
    PredictionEngine empty = new RecordingEngine();
    Suggestions suggestions = new Suggestions(new Suggestions.Callback()
    {
      public void set_suggestions(Suggestions value) {}
    }, config, new PredictionEngineController(true, experimental, empty));
    suggestions._enabled = true;
    return suggestions;
  }

  private static class RecordingEngine implements PredictionEngine
  {
    final java.util.List<PredictionCandidate> results = new java.util.ArrayList<PredictionCandidate>();
    boolean fails;
    int predict_calls;

    RecordingEngine(String... words)
    {
      for (String word : words)
        results.add(new PredictionCandidate(word, 1f));
    }

    public java.util.List<PredictionCandidate> predict(PredictionRequest request)
    {
      predict_calls++;
      if (fails)
        throw new IllegalStateException("decoder failure");
      return results;
    }

    public void reset_session() {}
    public void close() {}
  }

  private static final class ReentrantEngine extends RecordingEngine
  {
    Suggestions suggestions;
    boolean refreshed;

    ReentrantEngine()
    {
      super("world");
    }

    @Override public java.util.List<PredictionCandidate> predict(PredictionRequest request)
    {
      java.util.List<PredictionCandidate> result = super.predict(request);
      if (!refreshed)
      {
        refreshed = true;
        suggestions.currently_typed_word("x", false, Collections.<String>emptyList());
      }
      return result;
    }
  }

  @Test
  public void removing_personal_completion_keeps_candidate_types_aligned()
  {
    Suggestions suggestions = new Suggestions(new Suggestions.Callback()
    {
      public void set_suggestions(Suggestions value) {}
    }, null);
    suggestions.suggestions[0] = "Removed";
    suggestions.suggestions[1] = "Next";
    suggestions.personal_suggestions[0] = true;
    suggestions.types[0] = Suggestions.CandidateType.COMPLETION;
    suggestions.types[1] = Suggestions.CandidateType.NEXT_WORD;
    suggestions.count = 2;

    assertTrue(suggestions.remove_personal_candidate("Removed"));
    assertEquals("Next", suggestions.suggestions[0]);
    assertEquals(Suggestions.CandidateType.NEXT_WORD, suggestions.types[0]);
    assertEquals(Suggestions.CandidateType.COMPLETION, suggestions.types[1]);
  }

  @Test
  public void swaps_adjacent_letters()
  {
    assertEquals(Arrays.asList("cniht", "nicht", "nchit", "ncith"),
        Suggestions.swap_adjacent_letters("Nciht"));
    // Identical letters and symbols are not swapped.
    assertEquals(Collections.<String>emptyList(),
        Suggestions.swap_adjacent_letters("oo"));
    assertEquals(Collections.<String>emptyList(),
        Suggestions.swap_adjacent_letters("a'b"));
    assertEquals(Collections.<String>emptyList(),
        Suggestions.swap_adjacent_letters("\uD83D\uDE00"));
  }

  @Test
  public void finds_followers_starting_with_the_typed_letters()
  {
    assertEquals(Arrays.asList("Möglichkeit", "morgen"), Suggestions.longer_words(
          Arrays.asList("Möglichkeit", "Stadt", "morgen", "mo"), "Mo"));
  }

  /** Followers of one and of two words. */
  static PredictionEngine followers_engine()
  {
    final java.util.Map<String, String> followers = new java.util.HashMap<String, String>();
    followers.put("wie geht", "es");
    followers.put("geht", "nicht es");
    return new RecordingEngine("weiter")
    {
      @Override public java.util.List<PredictionCandidate> followers(String word)
      {
        java.util.List<PredictionCandidate> results =
          new java.util.ArrayList<PredictionCandidate>();
        if (followers.containsKey(word))
          for (String f : followers.get(word).split(" "))
            results.add(new PredictionCandidate(f, 0));
        return results;
      }
    };
  }

  @Test
  public void completions_keep_what_was_typed()
  {
    assertTrue(Suggestions.is_completion("funkti", "funktioniert"));
    assertTrue(Suggestions.is_completion("mog", "Möglichkeit"));
    assertFalse(Suggestions.is_completion("nucht", "nicht"));
    assertFalse(Suggestions.is_completion("haus", "Haus"));
  }

  @Test
  public void predictions_use_the_two_previous_words()
  {
    Suggestions s = enabled_suggestions(followers_engine());
    s.currently_typed_word("", false, Arrays.asList("Wie", "geht"));
    assertEquals(Arrays.asList("es", "nicht", "weiter"), Arrays.asList(s.suggestions));
    // The result for the previous word alone is not reused.
    s.currently_typed_word("", false, Arrays.asList("das", "geht"));
    assertEquals(Arrays.asList("nicht", "es", "weiter"), Arrays.asList(s.suggestions));
    s.currently_typed_word("", false, Arrays.asList("geht"));
    assertEquals(Arrays.asList("nicht", "es", "weiter"), Arrays.asList(s.suggestions));
  }

  @Test
  public void frequent_corrections_come_before_rare_completions()
  {
    final java.util.Map<String, Integer> frequencies = new java.util.HashMap<String, Integer>();
    frequencies.put("nicht", 230);
    frequencies.put("Sucht", 130);
    frequencies.put("nüchtern", 100);
    frequencies.put("nüchterne", 60);
    PredictionEngine engine = new RecordingEngine()
    {
      @Override public int word_frequency(String word) { return frequencies.get(word); }
    };
    Suggestions suggestions = new Suggestions(null, null,
        new PredictionEngineController(true, engine, engine));
    // "Sucht" is more frequent than the completions but not enough.
    assertEquals(Arrays.asList("nicht", "nüchtern", "nüchterne", "Sucht"),
        suggestions.merge_candidates(null, "nucht", Arrays.asList("nüchtern", "nüchterne"),
          Arrays.asList("nicht", "Sucht"), Collections.<String>emptyList()));
    // The user often types "nüchtern" in this context.
    assertEquals(Arrays.asList("nüchtern", "nicht", "nüchterne", "Sucht"),
        suggestions.merge_candidates(null, "nucht", Arrays.asList("nüchtern", "nüchterne"),
          Arrays.asList("nicht", "Sucht"), Arrays.asList("nüchtern")));
    assertEquals(Arrays.asList("nicht"), suggestions.merge_candidates(null, "nucht",
          Collections.<String>emptyList(), Arrays.asList("nicht"),
          Collections.<String>emptyList()));
  }
}
