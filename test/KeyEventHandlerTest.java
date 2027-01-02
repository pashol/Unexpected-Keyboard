package juloo.keyboard2;

import android.os.Handler;
import android.view.KeyEvent;
import android.view.inputmethod.InputConnection;
import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import org.junit.Test;
import juloo.keyboard2.stats.TypingStats;
import juloo.keyboard2.suggestions.Suggestions;
import juloo.keyboard2.suggestions.UserDictionary;
import juloo.keyboard2.suggestions.WordSequences;
import static org.junit.Assert.*;

public class KeyEventHandlerTest
{
  @Test
  public void candidate_case_for_shift_maps_shift_states()
  {
    assertEquals(Suggestions.CandidateCase.DEFAULT,
        KeyEventHandler.candidate_case_for_shift(Pointers.ShiftState.OFF));
    assertEquals(Suggestions.CandidateCase.TITLE,
        KeyEventHandler.candidate_case_for_shift(Pointers.ShiftState.SHIFTED));
    assertEquals(Suggestions.CandidateCase.UPPER,
        KeyEventHandler.candidate_case_for_shift(Pointers.ShiftState.LOCKED));
  }

  @Test
  public void punctuation_auto_spacing_accepts_only_single_supported_punctuation()
  {
    assertTrue(KeyEventHandler.is_auto_spacing_punctuation("."));
    assertTrue(KeyEventHandler.is_auto_spacing_punctuation(":"));
    assertFalse(KeyEventHandler.is_auto_spacing_punctuation("-"));
    assertFalse(KeyEventHandler.is_auto_spacing_punctuation(".."));
  }

  @Test
  public void learning_requires_enabled_unknown_letter_word_and_delimiter()
  {
    assertTrue(KeyEventHandler.should_learn_word(true, false, "unusual", " "));
    assertFalse(KeyEventHandler.should_learn_word(false, false, "unusual", " "));
    assertFalse(KeyEventHandler.should_learn_word(true, true, "unusual", " "));
    assertFalse(KeyEventHandler.should_learn_word(true, false, "two", "x"));
    assertFalse(KeyEventHandler.should_learn_word(true, false, "a-thing", "."));
  }

  @Test
  public void learning_recognizes_alternate_first_character_case()
  {
    KeyEventHandler.WordLookup lookup = new KeyEventHandler.WordLookup()
    {
      public boolean found(String word) { return word.equals("hello"); }
    };
    assertTrue(KeyEventHandler.dictionary_knows_word(lookup, "hello"));
    assertTrue(KeyEventHandler.dictionary_knows_word(lookup, "Hello"));
  }

  @Test
  public void empty_word_is_not_looked_up_or_learned_at_punctuation()
  {
    final int[] lookups = { 0 };
    KeyEventHandler.WordLookup lookup = new KeyEventHandler.WordLookup()
    {
      public boolean found(String word) { lookups[0]++; return false; }
    };

    assertFalse(KeyEventHandler.dictionary_knows_word(lookup, ""));
    assertEquals(0, lookups[0]);
    assertFalse(KeyEventHandler.should_learn_word(true, false, "", "."));
  }

  @Test
  public void autocomplete_is_skipped_once_after_undo()
  {
    assertFalse(KeyEventHandler.should_autocomplete_space(true));
    assertTrue(KeyEventHandler.should_autocomplete_space(false));
  }

  @Test
  public void entering_suggestion_appends_a_space()
  {
    FakeInputConnection connection = new FakeInputConnection();
    KeyEventHandler handler = new KeyEventHandler(null, new Receiver(connection.connection), null);

    handler.suggestion_entered("word");

    assertEquals("word ", connection.text());
  }

  @Test
  public void tapped_completion_replaces_typed_word_and_appends_space()
  {
    FakeInputConnection connection = new FakeInputConnection("Informa");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("Informa");

    handler.suggestion_entered("Informatik");

    assertEquals("Informatik ", connection.text());
    assertNull(handler.last_replaced_word);
  }

  @Test
  public void tapped_completion_has_no_space_when_disabled() throws Exception
  {
    Config config = config_with_initial_text("Informa", "");
    config.suggestions_add_space = false;
    FakeInputConnection connection = new FakeInputConnection("Informa");
    KeyEventHandler handler = started_handler(connection, config);

    handler.suggestion_entered("Informatik");
    assertEquals("Informatik", connection.text());
    handler.handle_space_bar();
    assertEquals("Informatik ", connection.text());
  }

  @Test
  public void punctuation_after_tapped_completion_replaces_its_automatic_space()
  {
    FakeInputConnection connection = new FakeInputConnection("Informa");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("Informa");
    handler.refresh_typing_config(false, false, false);

    handler.suggestion_entered("Informatik");
    handler.send_text(".");

    assertEquals("Informatik.", connection.text());
  }

  @Test
  public void backspace_after_tapped_completion_removes_only_its_space()
  {
    FakeInputConnection connection = new FakeInputConnection("Informa");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("Informa");

    handler.suggestion_entered("Informatik");
    handler.handle_backspace();

    assertEquals("Informatik", connection.text());
  }

  @Test
  public void backspace_removes_an_emoji_with_its_skin_tone()
  {
    FakeInputConnection connection = new FakeInputConnection("hi👍🏿👍🏿");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("hi👍🏿👍🏿");

    handler.handle_backspace();
    assertEquals("hi👍🏿", connection.text());
    handler.handle_backspace();
    assertEquals("hi", connection.text());
    assertEquals("hi", handler._typedword.get());
    handler.handle_backspace();
    assertEquals("h", connection.text());
    assertEquals("h", handler._typedword.get());
  }

  @Test
  public void backspace_after_tapped_completion_restores_composing_word()
  {
    FakeInputConnection connection = new FakeInputConnection("Informa");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("Informa");

    handler.suggestion_entered("Informatik");
    handler.handle_backspace();

    assertEquals("Informatik", handler._typedword.get());
    handler.handle_backspace();
    assertEquals("Informati", handler._typedword.get());
    handler.send_text("x", false);

    assertEquals("Informatix", connection.text());
    assertEquals("Informatix", handler._typedword.get());
  }

  @Test
  public void backspace_after_space_bar_completion_restores_typed_word()
  {
    FakeInputConnection connection = new FakeInputConnection("Informa");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("Informa");
    handler._space_bar_auto_complete = true;
    handler._suggestions.suggestions[0] = "Informatik";
    handler._suggestions.count = 1;

    handler.handle_space_bar();
    handler._last_action = KeyEventHandler.LastAction.SUGGESTION_ENTERED;
    handler.handle_backspace();

    assertEquals("Informa", connection.text());
  }

  @Test
  public void space_does_not_arm_autocomplete_undo_for_unchanged_candidate()
  {
    FakeInputConnection connection = new FakeInputConnection("typed");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("typed");
    handler._space_bar_auto_complete = true;
    handler._suggestions.suggestions[0] = "typed";
    handler._suggestions.count = 1;

    handler.handle_space_bar();

    assertEquals("typed ", connection.text());
    assertNull(handler.last_replaced_word);
  }

  @Test
  public void space_autocomplete_accepts_case_only_completion()
  {
    FakeInputConnection connection = new FakeInputConnection("typed");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("typed");
    handler._space_bar_auto_complete = true;
    handler._suggestions.suggestions[0] = "Typed";
    handler._suggestions.count = 1;

    handler.handle_space_bar();

    assertEquals("Typed ", connection.text());
    assertEquals("typed", handler.last_replaced_word);
    assertEquals("typed ".length(), handler.last_replacement.length());
  }

  @Test
  public void next_word_candidate_tap_batches_an_append_without_deleting_adjacent_text()
  {
    FakeInputConnection connection = new FakeInputConnection("hello !");
    connection.cursor = 6;
    KeyEventHandler handler = new_handler(connection);

    handler.candidate_entered("world", Suggestions.CandidateType.NEXT_WORD);

    assertEquals("hello world !", connection.text());
    assertEquals(0, connection.delete_calls);
    assertEquals(1, connection.begin_batch_calls);
    assertEquals(1, connection.end_batch_calls);
  }

  @Test
  public void backspace_after_tapped_next_word_removes_only_its_space()
  {
    FakeInputConnection connection = new FakeInputConnection("hello ");
    KeyEventHandler handler = new_handler(connection);

    handler.next_word_entered("world");
    handler.handle_backspace();

    assertEquals("hello world", connection.text());
  }

  /** The next word "funktioniert" is suggested. */
  KeyEventHandler next_word_handler(FakeInputConnection connection, String before,
      String after) throws Exception
  {
    KeyEventHandler handler = started_handler(connection,
        config_with_initial_text(before, after));
    handler._space_bar_auto_complete = true;
    suggest_next_word(handler, "funktioniert");
    return handler;
  }

  static void suggest_next_word(KeyEventHandler handler, String word)
  {
    handler._suggestions.set_next_word_candidates(Collections.singletonList(
          new juloo.keyboard2.prediction.PredictionCandidate(word, 1.f)));
  }

  static final KeyValue SPACE = KeyValue.getKeyByName("space");

  @Test
  public void second_space_enters_the_next_word_and_backspace_removes_it() throws Exception
  {
    FakeInputConnection connection = new FakeInputConnection("das ");
    KeyEventHandler handler = next_word_handler(connection, "das ", "");
    handler.key_up(SPACE, Pointers.Modifiers.EMPTY);
    assertEquals("das funktioniert ", connection.text());
    suggest_next_word(handler, "nicht");
    handler.key_up(SPACE, Pointers.Modifiers.EMPTY);
    assertEquals("das funktioniert nicht ", connection.text());
    handler.key_up(KeyValue.getKeyByName("backspace"), Pointers.Modifiers.EMPTY);
    assertEquals("das funktioniert ", connection.text());
    assertFalse(handler._learn_undone_autocomplete);
  }

  @Test
  public void space_does_not_enter_the_next_word_when_unexpected() throws Exception
  {
    // Held
    FakeInputConnection connection = new FakeInputConnection("das ");
    next_word_handler(connection, "das ", "").key_repeated(SPACE, Pointers.Modifiers.EMPTY);
    assertEquals("das  ", connection.text());
    // Disabled
    connection = new FakeInputConnection("das ");
    KeyEventHandler handler = next_word_handler(connection, "das ", "");
    handler._space_bar_auto_complete = false;
    handler.key_up(SPACE, Pointers.Modifiers.EMPTY);
    assertEquals("das  ", connection.text());
    // In front of a word
    connection = new FakeInputConnection("das geht");
    connection.cursor = 4;
    next_word_handler(connection, "das ", "geht").key_up(SPACE, Pointers.Modifiers.EMPTY);
    assertEquals("das  geht", connection.text());
  }

  @Test
  public void candidate_entry_replaces_completion_and_appends_space()
  {
    FakeInputConnection connection = new FakeInputConnection("hel");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("hel");

    handler.candidate_entered("hello", Suggestions.CandidateType.COMPLETION);

    assertEquals("hello ", connection.text());
    assertEquals(1, connection.delete_calls);
  }

  @Test
  public void tapped_candidate_preserves_displayed_casing()
  {
    FakeInputConnection connection = new FakeInputConnection("informa");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("informa");

    handler.candidate_entered("InFoRmAtIk", Suggestions.CandidateType.COMPLETION);

    assertEquals("InFoRmAtIk ", connection.text());
  }

  @Test
  public void one_shot_shift_leaves_editor_word_unchanged()
  {
    FakeInputConnection connection = new FakeInputConnection("hello");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("hello");

    handler.key_down(KeyValue.SHIFT, false);
    handler.mods_changed(Pointers.Modifiers.EMPTY.with_extra_mod(KeyValue.SHIFT),
        Pointers.ShiftState.SHIFTED);

    assertEquals("hello", connection.text());
    assertEquals(0, connection.after_cursor_request);
    assertEquals(0, connection.delete_calls);
  }

  @Test
  public void shift_at_internal_cursor_leaves_editor_word_unchanged()
  {
    FakeInputConnection connection = new FakeInputConnection("hello world");
    connection.cursor = 3;
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("hello");

    handler.key_down(KeyValue.SHIFT, false);
    handler.mods_changed(Pointers.Modifiers.EMPTY.with_extra_mod(KeyValue.SHIFT),
        Pointers.ShiftState.SHIFTED);

    assertEquals("hello world", connection.text());
    assertEquals(3, connection.cursor);
    assertEquals(0, connection.delete_calls);
  }

  @Test
  public void locked_shift_leaves_editor_word_unchanged()
  {
    FakeInputConnection connection = new FakeInputConnection("hello");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("hello");

    handler.key_down(KeyValue.SHIFT, false);
    handler.mods_changed(Pointers.Modifiers.EMPTY.with_extra_mod(KeyValue.SHIFT),
        Pointers.ShiftState.LOCKED);

    assertEquals("hello", connection.text());
    assertEquals(0, connection.after_cursor_request);
    assertEquals(0, connection.delete_calls);
  }

  @Test
  public void auto_space_decision_uses_current_preference_and_editor_gate()
  {
    assertTrue(KeyEventHandler.should_auto_space_after_punctuation(true, false, "."));
    assertFalse(KeyEventHandler.should_auto_space_after_punctuation(false, false, "."));
    assertFalse(KeyEventHandler.should_auto_space_after_punctuation(true, true, "."));
  }

  @Test
  public void punctuation_plan_removes_only_automatic_space_and_adds_one_space()
  {
    assertEquals("! ", KeyEventHandler.auto_space_text("!", false));
    assertEquals("!", KeyEventHandler.auto_space_text("!", true));
    assertTrue(KeyEventHandler.should_remove_auto_space(true, "!"));
    assertFalse(KeyEventHandler.should_remove_auto_space(false, "!"));
  }

  @Test
  public void handler_removes_prior_automatic_space_before_next_punctuation()
  {
    FakeInputConnection connection = new FakeInputConnection();
    KeyEventHandler handler = new_handler(connection);

    handler.send_text(".", true);
    handler.send_text("!", true);

    assertEquals(".! ", connection.text());
  }

  @Test
  public void cursor_movement_clears_automatic_space_before_punctuation()
  {
    FakeInputConnection connection = new FakeInputConnection();
    KeyEventHandler handler = new_handler(connection);

    handler.send_text(".", true);
    connection.cursor--;
    handler.selection_updated(2, 1, 1);
    handler.send_text("!", true);

    assertFalse(handler._auto_space_inserted);
    assertEquals(".! ", connection.text());
  }

  @Test
  public void learning_adds_unknown_words_only_when_enabled() throws Exception
  {
    UserDictionary dictionary = dictionary();
    assertFalse(KeyEventHandler.learn_word(dictionary, true, false, "unusual", " ", false));
    assertFalse(dictionary.contains("unusual"));
    assertTrue(KeyEventHandler.learn_word(dictionary, true, false, "unusual", " ", false));
    assertTrue(dictionary.contains("unusual"));
    for (int i = 0; i < 2; i++)
    {
      assertFalse(KeyEventHandler.learn_word(dictionary, false, false, "disabled", " ", false));
      assertFalse(KeyEventHandler.learn_word(dictionary, true, true, "known", " ", false));
    }
  }

  @Test
  public void undo_state_allows_original_word_to_be_learned_on_next_delimiter()
      throws Exception
  {
    UserDictionary dictionary = dictionary();
    assertTrue(KeyEventHandler.should_learn_after_autocomplete_undo(true, "typed", "."));
    assertTrue(KeyEventHandler.learn_word(dictionary, true, false, "typed", ".", true));
    assertTrue(dictionary.contains("typed"));
  }

  @Test
  public void handler_reads_refreshed_auto_space_preference_and_editor_exclusion()
      throws Exception
  {
    FakeInputConnection connection = new FakeInputConnection("word");
    KeyEventHandler handler = new_handler(connection);
    handler.refresh_typing_config(true, false, false);
    handler.send_text(".");
    handler.refresh_typing_config(false, false, false);
    handler.send_text("!");
    handler.refresh_typing_config(true, true, false);
    handler.send_text("?");

    assertEquals("word.!?", connection.text());
  }

  @Test
  public void handler_learns_only_enabled_unknown_words_and_learns_after_undo()
      throws Exception
  {
    UserDictionary dictionary = dictionary();
    set_user_dictionary_instance(dictionary);
    FakeInputConnection connection = new FakeInputConnection("typed");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;

    handler.refresh_typing_config(false, false, false);
    handler._typedword.set_current_word("disabled");
    handler.send_text(" ");
    handler._typedword.set_current_word("disabled");
    handler.send_text(" ");
    assertFalse(dictionary.contains("disabled"));

    handler.refresh_typing_config(false, false, true);
    handler._typedword.set_current_word("unknown");
    handler.send_text(" ");
    assertFalse(dictionary.contains("unknown"));
    handler._typedword.set_current_word("unknown");
    handler.send_text(" ");
    assertTrue(dictionary.contains("unknown"));

    connection = new FakeInputConnection("typed");
    handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("typed");
    handler.refresh_typing_config(false, false, true);
    handler._space_bar_auto_complete = true;
    handler._suggestions.suggestions[0] = "corrected";
    handler._suggestions.count = 1;
    handler.handle_space_bar();
    handler._last_action = KeyEventHandler.LastAction.SUGGESTION_ENTERED;
    handler.handle_backspace();
    handler.send_text(".");
    assertTrue(dictionary.contains("typed"));
  }

  @Test
  public void removed_personal_candidate_is_not_used_by_space_autocomplete()
  {
    FakeInputConnection connection = new FakeInputConnection();
    KeyEventHandler handler = new_handler(connection);
    handler._suggestions.suggestions[0] = "Removed";
    handler._suggestions.personal_suggestions[0] = true;
    handler._suggestions.count = 1;
    assertTrue(handler._suggestions.remove_personal_candidate("Removed"));
    handler._space_bar_auto_complete = true;

    handler.handle_space_bar();

    assertEquals(" ", connection.text());
  }

  @Test
  public void next_word_candidate_is_not_used_by_space_autocomplete()
  {
    FakeInputConnection connection = new FakeInputConnection();
    KeyEventHandler handler = new_handler(connection);
    handler._suggestions.suggestions[0] = "world";
    handler._suggestions.types[0] = Suggestions.CandidateType.NEXT_WORD;
    handler._suggestions.count = 1;
    handler._space_bar_auto_complete = true;

    handler.handle_space_bar();

    assertEquals(" ", connection.text());
  }

  @Test
  public void startup_retains_suggestions_for_initial_typed_word() throws Exception
  {
    UserDictionary dictionary = dictionary();
    dictionary.add("initial");
    set_user_dictionary_instance(dictionary);
    FakeInputConnection connection = new FakeInputConnection("initial");
    Receiver receiver = new Receiver(connection.connection);
    Config config = config_with_initial_text("initial", "");
    config.user_dictionary_enabled = true;
    config.suggestions = true;
    config.editor_config.should_show_candidates_view = true;
    KeyEventHandler handler = new KeyEventHandler(config, receiver,
        new juloo.keyboard2.suggestions.Suggestions(receiver, config));

    handler.started();

    assertEquals(1, receiver.suggestion_updates);
    assertEquals(1, receiver.last_suggestions.count);
    assertEquals("initial", receiver.last_suggestions.suggestions[0]);
  }

  KeyEventHandler started_handler(FakeInputConnection connection, Config config)
  {
    Receiver receiver = new Receiver(connection.connection);
    KeyEventHandler handler = new KeyEventHandler(config, receiver,
        new Suggestions(receiver, config));
    handler.started();
    return handler;
  }

  void type(KeyEventHandler handler, String text)
  {
    for (char c : text.toCharArray())
      handler.send_text(String.valueOf(c));
  }

  @Test
  public void typing_after_splitting_a_word_or_completing_inside_it() throws Exception
  {
    FakeInputConnection connection = new FakeInputConnection("hello");
    connection.cursor = 3;
    KeyEventHandler handler = started_handler(connection,
        config_with_initial_text("hel", "lo"));
    type(handler, " abc");
    assertEquals("hel abclo", connection.text());
    assertEquals("abclo", handler._typedword.get());

    connection = new FakeInputConnection("hello");
    connection.cursor = 3;
    handler = started_handler(connection, config_with_initial_text("hel", "lo"));
    handler.suggestion_entered("hello");
    type(handler, "abc");
    assertEquals("hello abc", connection.text());
    assertEquals("abc", handler._typedword.get());
  }

  @Test
  public void space_bar_keeps_the_word_when_the_language_is_unclear() throws Exception
  {
    FakeInputConnection connection = new FakeInputConnection("wor");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("wor");
    handler._space_bar_auto_complete = true;
    handler._suggestions.suggestions[0] = "world";
    handler._suggestions.count = 1;
    java.lang.reflect.Field field =
      Suggestions.class.getDeclaredField("_can_replace_typed_word");
    field.setAccessible(true);
    field.set(handler._suggestions, false);
    handler.handle_space_bar();
    assertEquals("wor ", connection.text());
  }

  @Test
  public void backspace_does_not_undo_autocomplete_after_cursor_moved()
  {
    FakeInputConnection connection = new FakeInputConnection("one two wor");
    KeyEventHandler handler = new_handler(connection);
    handler._typedword._enabled = true;
    handler._typedword.set_current_word("one two wor");
    handler._space_bar_auto_complete = true;
    handler._suggestions.suggestions[0] = "world";
    handler._suggestions.count = 1;
    handler.handle_space_bar();
    handler._last_action = KeyEventHandler.LastAction.SUGGESTION_ENTERED;
    connection.cursor = 7;
    handler.handle_backspace();
    assertEquals("one tw world ", connection.text());
  }

  @Test
  public void auto_space_ignores_numbers_macros_and_redundant_spaces() throws Exception
  {
    Config config = config_with_initial_text("", "");
    config.auto_space_after_punct = true;

    FakeInputConnection connection = new FakeInputConnection();
    KeyEventHandler handler = started_handler(connection, config);
    type(handler, "3.14 12:30");
    assertEquals("3.14 12:30", connection.text());

    connection = new FakeInputConnection();
    handler = started_handler(connection, config);
    handler.evaluate_macro(new KeyValue[]{
      KeyValue.makeCharKey(':'), KeyValue.makeCharKey(')') });
    assertEquals(":)", connection.text());

    connection = new FakeInputConnection();
    handler = started_handler(connection, config);
    type(handler, "yes,");
    handler.handle_space_bar();
    type(handler, "ok");
    assertEquals("yes, ok", connection.text());
    handler.handle_space_bar();
    handler.handle_space_bar();
    assertEquals("yes, ok  ", connection.text());
  }

  @Test
  public void suggestion_reuses_the_following_space() throws Exception
  {
    FakeInputConnection connection = new FakeInputConnection("wor foo");
    connection.cursor = 3;
    KeyEventHandler handler = started_handler(connection,
        config_with_initial_text("wor", " foo"));
    handler.suggestion_entered("world");
    assertEquals("world foo", connection.text());
  }

  @Test
  public void learns_only_when_the_editor_allows_it() throws Exception
  {
    UserDictionary dictionary = dictionary();
    set_user_dictionary_instance(dictionary);
    Config config = config_with_initial_text("", "");
    config.user_dictionary_enabled = true;
    KeyEventHandler handler = started_handler(new FakeInputConnection(), config);
    type(handler, "secret secret ");
    assertFalse(dictionary.contains("secret"));
    config.editor_config.allow_learning = true;
    type(handler, "public ");
    assertFalse(dictionary.contains("public"));
    type(handler, "public ");
    assertTrue(dictionary.contains("public"));
  }

  @Test
  public void tapping_the_typed_word_learns_it_immediately() throws Exception
  {
    UserDictionary dictionary = dictionary();
    set_user_dictionary_instance(dictionary);
    Config config = config_with_initial_text("", "");
    config.user_dictionary_enabled = true;
    KeyEventHandler handler = started_handler(new FakeInputConnection(), config);
    type(handler, "secret");
    handler.suggestion_entered("secret");
    assertFalse(dictionary.contains("secret"));
    config.editor_config.allow_learning = true;
    type(handler, "zürileu");
    handler.suggestion_entered("zürileu");
    assertTrue(dictionary.contains("zürileu"));
    type(handler, "zür");
    handler.suggestion_entered("Zürich");
    assertFalse(dictionary.contains("Zürich"));
  }

  @Test
  public void tapped_personal_words_are_ranked_higher() throws Exception
  {
    UserDictionary dictionary = dictionary();
    dictionary.add("Annabelle");
    dictionary.add("Annika");
    set_user_dictionary_instance(dictionary);
    Config config = config_with_initial_text("", "");
    config.user_dictionary_enabled = true;
    config.editor_config.allow_learning = true;
    KeyEventHandler handler = started_handler(new FakeInputConnection(), config);
    type(handler, "ann");
    handler.suggestion_entered("Annika");
    assertArrayEquals(new String[] { "Annika", "Annabelle" },
        dictionary.find_prefix("ann", 2));
  }

  @Test
  public void no_suggestions_when_disabled_in_settings() throws Exception
  {
    UserDictionary dictionary = dictionary();
    dictionary.add("Überwald");
    set_user_dictionary_instance(dictionary);
    Config config = config_with_initial_text("", "");
    config.user_dictionary_enabled = true;
    config.editor_config.should_show_candidates_view = true;
    KeyEventHandler handler = started_handler(new FakeInputConnection(), config);
    type(handler, "überw");
    assertEquals(0, handler._suggestions.count);
    config.suggestions = true;
    handler = started_handler(new FakeInputConnection(), config);
    type(handler, "überw");
    assertEquals("Überwald", handler._suggestions.suggestions[0]);
  }

  @Test
  public void selection_forgets_previous_word_and_sentence_start() throws Exception
  {
    Config config = config_with_initial_text("old", "");
    FakeInputConnection connection = new FakeInputConnection("old");
    KeyEventHandler handler = started_handler(connection, config);
    config.editor_config.initial_sel_start = 0;
    handler.started();
    handler._typedword.typed("n");
    assertEquals("n", handler._typedword.get());
    assertFalse(handler._typedword.sentence_start());
  }

  KeyEventHandler new_handler(FakeInputConnection connection)
  {
    Receiver receiver = new Receiver(connection.connection);
    return new KeyEventHandler(null, receiver, new juloo.keyboard2.suggestions.Suggestions(receiver, null));
  }

  UserDictionary dictionary() throws Exception
  {
    File directory = java.nio.file.Files.createTempDirectory("key-handler").toFile();
    java.lang.reflect.Constructor<UserDictionary> constructor =
      UserDictionary.class.getDeclaredConstructor(File.class);
    constructor.setAccessible(true);
    return constructor.newInstance(new File(directory, "user_words.txt"));
  }

  Config config_with_initial_text(String before, String after) throws Exception
  {
    Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
    java.lang.reflect.Field field = unsafeClass.getDeclaredField("theUnsafe");
    field.setAccessible(true);
    Object unsafe = field.get(null);
    Method allocate = unsafeClass.getMethod("allocateInstance", Class.class);
    Config config = (Config)allocate.invoke(unsafe, Config.class);
    config.editor_config = new EditorConfig();
    config.suggestions_add_space = true;
    config.editor_config.initial_text_before_cursor = before;
    config.editor_config.initial_text_after_cursor = after;
    config.editor_config.initial_sel_start = before.length();
    config.editor_config.initial_sel_end = before.length();
    return config;
  }

  void set_user_dictionary_instance(UserDictionary dictionary) throws Exception
  {
    java.lang.reflect.Field field = UserDictionary.class.getDeclaredField("_instance");
    field.setAccessible(true);
    field.set(null, dictionary);
  }

  @Test
  public void captured_text_is_not_sent_to_the_editor()
  {
    FakeInputConnection connection = new FakeInputConnection("text");
    KeyEventHandler handler = new_handler(connection);
    final StringBuilder captured = new StringBuilder();
    handler.set_capture(new KeyEventHandler.TextCapture()
        {
          public void capture_text(String t) { captured.append(t); }
          public void capture_backspace() { captured.append("<"); }
          public void capture_clear() { captured.append("C"); }
          public void capture_enter() { captured.append("E"); }
          public void capture_cancel() { captured.append("X"); }
        });

    for (String key : new String[] { "a", "space", "backspace", "delete_word", "enter", "esc", "paste", "tab" })
      handler.key_up(KeyValue.getKeyByName(key), Pointers.Modifiers.EMPTY);

    assertEquals("a <CEX", captured.toString());
    assertEquals("text", connection.text());

    handler.set_capture(null);
    handler.key_up(KeyValue.getKeyByName("a"), Pointers.Modifiers.EMPTY);
    assertEquals("texta", connection.text());
  }

  static class Receiver implements KeyEventHandler.IReceiver
  {
    final InputConnection connection;
    int shift_changes = 0;
    int suggestion_updates = 0;
    juloo.keyboard2.suggestions.Suggestions last_suggestions;

    Receiver(InputConnection connection) { this.connection = connection; }
    public void handle_event_key(KeyValue.Event event) {}
    public void set_shift_state(boolean state, boolean lock) { shift_changes++; }
    public void set_compose_pending(boolean pending) {}
    public void selection_state_changed(boolean selection) {}
    public InputConnection getCurrentInputConnection() { return connection; }
    public Handler getHandler() { return null; }
    public void set_suggestions(juloo.keyboard2.suggestions.Suggestions suggestions)
    {
      suggestion_updates++;
      last_suggestions = suggestions;
    }
  }

  static class FakeInputConnection implements InvocationHandler
  {
    StringBuilder text;
    int cursor;
    int after_cursor_request = 0;
    int delete_calls = 0;
    int begin_batch_calls = 0;
    int end_batch_calls = 0;

    FakeInputConnection()
    {
      this("");
    }

    FakeInputConnection(String text)
    {
      this.text = new StringBuilder(text);
      cursor = text.length();
      connection = (InputConnection)Proxy.newProxyInstance(
          InputConnection.class.getClassLoader(), new Class[] { InputConnection.class }, this);
    }

    final InputConnection connection;

    public Object invoke(Object proxy, Method method, Object[] args)
    {
      if (method.getName().equals("commitText"))
      {
        String inserted = args[0].toString();
        text.insert(cursor, inserted);
        cursor += inserted.length();
      }
      if (method.getName().equals("getTextAfterCursor"))
      {
        after_cursor_request = ((Integer)args[0]).intValue();
        return text.substring(cursor, Math.min(text.length(), cursor + after_cursor_request));
      }
      if (method.getName().equals("getTextBeforeCursor"))
      {
        int count = ((Integer)args[0]).intValue();
        return text.substring(Math.max(0, cursor - count), cursor);
      }
      if (method.getName().equals("deleteSurroundingText"))
      {
        delete_calls++;
        int before = ((Integer)args[0]).intValue();
        int after = ((Integer)args[1]).intValue();
        text.delete(cursor - before, cursor + after);
        cursor -= before;
      }
      if (method.getName().equals("sendKeyEvent"))
      {
        KeyEventHandler.SentKeyEvent event =
          (KeyEventHandler.SentKeyEvent)args[0];
        if (event.action == KeyEvent.ACTION_UP && event.code == KeyEvent.KEYCODE_DEL
            && cursor > 0)
        {
          text.deleteCharAt(cursor - 1);
          cursor--;
        }
      }
      if (method.getName().equals("beginBatchEdit"))
        begin_batch_calls++;
      if (method.getName().equals("endBatchEdit"))
        end_batch_calls++;
      Class<?> type = method.getReturnType();
      if (type == Boolean.TYPE) return true;
      if (type == Integer.TYPE) return 0;
      return null;
    }

    String text() { return text.toString(); }
  }

  @Test
  public void typing_statistics_record_a_corrected_character() throws Exception
  {
    TypingStats stats = typing_stats();
    FakeInputConnection connection = new FakeInputConnection();
    KeyEventHandler handler = statistics_handler(connection, true, true);

    press(handler, "n");
    press(handler, "backspace");
    press(handler, "m");

    assertEquals("m", connection.text());
    assertEquals(2, stats.total(TypingStats.CHARACTERS));
    assertEquals(1, stats.total(TypingStats.BACKSPACES));
    assertEquals(1, stats.substitution("l", "n", "m").n);
    assertEquals(1, stats.deleted_count("l", "n"));
    assertEquals(1, stats.key("l", "backspace").n);
    TypingStats.set_instance(null);
  }

  @Test
  public void typing_statistics_need_the_option_and_a_safe_editor() throws Exception
  {
    TypingStats stats = typing_stats();
    for (boolean[] flags : new boolean[][] { { false, true }, { true, false } })
    {
      KeyEventHandler handler = statistics_handler(new FakeInputConnection(),
          flags[0], flags[1]);
      press(handler, "a");
      press(handler, "backspace");
    }

    assertEquals(0, stats.total(TypingStats.CHARACTERS));
    assertEquals(0, stats.total(TypingStats.BACKSPACES));
    assertNull(stats.key("l", "a"));
    TypingStats.set_instance(null);
  }

  @Test
  public void text_that_was_not_typed_breaks_the_correction() throws Exception
  {
    TypingStats stats = typing_stats();
    KeyEventHandler handler =
      statistics_handler(new FakeInputConnection(), true, true);

    press(handler, "n");
    handler.paste_from_clipboard_pane("secret");
    press(handler, "backspace");
    press(handler, "m");

    assertNull(stats.substitution("l", "n", "m"));
    assertFalse(stats.to_json().contains("secret"));
    TypingStats.set_instance(null);
  }

  TypingStats typing_stats() throws Exception
  {
    File directory = java.nio.file.Files.createTempDirectory("stats").toFile();
    TypingStats stats = new TypingStats(new File(directory, "s.json"));
    TypingStats.set_instance(stats);
    return stats;
  }

  KeyEventHandler statistics_handler(FakeInputConnection connection,
      boolean enabled, boolean allowed) throws Exception
  {
    Config config = config_with_initial_text("", "");
    config.typing_statistics = enabled;
    config.editor_config.allow_statistics = allowed;
    return started_handler(connection, config);
  }

  void press(KeyEventHandler handler, String key)
  {
    KeyValue value = KeyValue.getKeyByName(key);
    handler.key_touched(new TypingStats.Touch("l",
          KeyEventHandler.statistics_label(value), 0.f, 0.f, 0.f, 0.f, 1.f,
          1.f, false));
    handler.key_up(value, Pointers.Modifiers.EMPTY);
  }

  WordSequencesFixture sequences_fixture(String text) throws Exception
  {
    return new WordSequencesFixture(text);
  }

  /** An editor with word sequences enabled and no dictionary. Words are learned
      the second time. */
  class WordSequencesFixture
  {
    final FakeInputConnection connection;
    final Config config;
    final KeyEventHandler handler;

    WordSequencesFixture(String text) throws Exception
    {
      set_user_dictionary_instance(null);
      File file = new File(java.nio.file.Files.createTempDirectory("seq").toFile(), "s");
      java.lang.reflect.Constructor<WordSequences> constructor =
        WordSequences.class.getDeclaredConstructor(File.class,
            Class.forName("juloo.keyboard2.suggestions.UserDictionary$Clock"));
      constructor.setAccessible(true);
      java.lang.reflect.Field clock = UserDictionary.class.getDeclaredField("SYSTEM_CLOCK");
      clock.setAccessible(true);
      set_instance(constructor.newInstance(file, clock.get(null)));
      connection = new FakeInputConnection(text);
      config = config_with_initial_text(text, "");
      config.suggestions = true;
      config.next_word_predictions_enabled = true;
      config.learn_word_sequences = true;
      config.editor_config.allow_learning = true;
      config.editor_config.should_show_candidates_view = true;
      handler = started_handler(connection, config);
    }

    void set_instance(WordSequences s) throws Exception
    {
      java.lang.reflect.Field field = WordSequences.class.getDeclaredField("_instance");
      field.setAccessible(true);
      field.set(null, s);
    }

    String learned(String previous)
    {
      handler.finished();
      return WordSequences.instance().followers(previous, true).toString();
    }
  }

  @Test
  public void learns_and_suggests_word_sequences() throws Exception
  {
    WordSequencesFixture f = sequences_fixture("");
    try
    {
      type(f.handler, "en schöne abig, en schöne abig. Sali en ");
      assertEquals("[abig]", f.learned("schöne"));
      assertEquals("[schöne]", f.learned("en"));
      assertEquals("[]", f.learned("abig"));
      assertEquals("schöne", f.handler._suggestions.suggestions[0]);
      assertEquals(Suggestions.CandidateType.NEXT_WORD, f.handler._suggestions.types[0]);
      type(f.handler, "s");
      assertEquals("schöne", f.handler._suggestions.suggestions[0]);
      type(f.handler, "c");
      assertEquals("schöne", f.handler._suggestions.suggestions[0]);
      // Not shown nor learned in private editors
      f.config.editor_config.allow_learning = false;
      type(f.handler, "h");
      assertEquals(0, f.handler._suggestions.count);
      type(f.handler, "luss en schluss ");
      assertEquals("[schöne]", f.learned("en"));
    }
    finally { f.set_instance(null); }
  }

  @Test
  public void one_letter_is_not_completed_by_the_space_bar() throws Exception
  {
    WordSequencesFixture f = sequences_fixture("");
    try
    {
      type(f.handler, "en schöne en schöne en s");
      f.handler._space_bar_auto_complete = true;
      f.handler.handle_space_bar();
      assertTrue(f.connection.text(), f.connection.text().endsWith("en s "));
    }
    finally { f.set_instance(null); }
  }

  @Test
  public void corrected_words_are_not_learned_in_sequences() throws Exception
  {
    WordSequencesFixture f = sequences_fixture("");
    try
    {
      for (int i = 0; i < 2; i++)
      {
        type(f.handler, "en schone ");
        f.handler.handle_backspace();
        f.handler._typedword.set_current_word("en ");
        type(f.handler, "schöne ");
      }
      assertEquals("[schöne]", f.learned("en"));
    }
    finally { f.set_instance(null); }
  }

  @Test
  public void last_word_is_learned_when_the_message_is_sent() throws Exception
  {
    WordSequencesFixture f = sequences_fixture("");
    try
    {
      type(f.handler, "bis morn");
      f.handler.key_up(KeyValue.getKeyByName("action"), Pointers.Modifiers.EMPTY);
      f.handler._typedword.set_current_word("");
      // Sent with a button of the app, which clears the text.
      type(f.handler, "bis morn");
      f.handler._typedword._enabled = false; // Can't query the editor
      f.handler.selection_updated(8, 0, 0);
      assertEquals("[morn]", f.learned("bis"));
    }
    finally { f.set_instance(null); }
  }
}
