package juloo.keyboard2;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import juloo.keyboard2.stats.TypingStats;
import juloo.keyboard2.suggestions.Suggestions;
import juloo.keyboard2.suggestions.TypingLanguages;
import juloo.keyboard2.suggestions.UserDictionary;
import juloo.keyboard2.suggestions.WordSequences;

public final class KeyEventHandler
  implements Config.IKeyEventHandler,
             ClipboardHistoryService.ClipboardPasteCallback,
             CurrentlyTypedWord.Callback
{
  Config _config;
  IReceiver _recv;
  Autocapitalisation _autocap;
  Suggestions _suggestions;
  CurrentlyTypedWord _typedword;
  /** State of the system modifiers. It is updated whether a modifier is down
      or up and a corresponding key event is sent. */
  Pointers.Modifiers _mods;
  /** Consistent with [_mods]. This is a mutable state rather than computed
      from [_mods] to ensure that the meta state is correct while up and down
      events are sent for the modifier keys. */
  int _meta_state = 0;
  /** Whether to force sending arrow keys to move the cursor when
      [setSelection] could be used instead. */
  boolean _move_cursor_force_fallback = false;
  /** Whether the space bar automatically enters the best suggestion. */
  boolean _space_bar_auto_complete = false;
  boolean _auto_space_inserted = false;
  boolean _learn_undone_autocomplete = false;
  boolean _auto_space_after_punct = true;
  boolean _no_auto_space_after_punct = false;
  /** Whether a key from a macro is being handled. Macros are typed verbatim. */
  boolean _evaluating_macro = false;
  /** Whether the key being handled is held. */
  private boolean _repeating = false;
  boolean _user_dictionary_enabled = false;
  /** Remember the action that was handled. This is used by autocorrect. */
  LastAction _last_action = null;
  LastAction _next_last_action = null;
  /** If not [null], receives what is typed instead of the editor. */
  TextCapture _capture = null;
  /** Whether [_typedword] is about the current editor. */
  private boolean _editing = false;

  /** The last two words that were typed. Learned when the user continues
      without correcting them, see [learn_sequence]. */
  String _sequence_previous = null;
  String _sequence_word = null;

  /** Where the next released key was pressed. */
  private TypingStats.Touch _next_touch = null;
  /** Press that is being handled, [null] for repeated keys and macros. */
  private TypingStats.Touch _touch = null;

  public KeyEventHandler(Config conf, IReceiver recv, Suggestions sg)
  {
    _config = conf;
    _recv = recv;
    Handler handler = recv.getHandler();
    _autocap = new Autocapitalisation(handler,
        this.new Autocapitalisation_callback());
    _mods = Pointers.Modifiers.EMPTY;
    _suggestions = sg;
    _typedword = new CurrentlyTypedWord(handler, this);
  }

  /** Editing is about to stop. */
  public void finished()
  {
    commit_sequence();
    _editing = false;
  }

  /** Editing just started. */
  public void started()
  {
    _editing = true;
    _sequence_word = null;
    InputConnection ic = _recv.getCurrentInputConnection();
    _autocap.started(_config, ic);
    _suggestions.started();
    _typedword.started(_config, ic);
    _move_cursor_force_fallback =
      _config.editor_config.should_move_cursor_force_fallback;
    _space_bar_auto_complete = _config.space_bar_auto_complete;
    refresh_typing_config_from_config();
    _last_action = null;
    _auto_space_inserted = false;
    _learn_undone_autocomplete = false;
    _next_touch = null;
    forget_statistics_context();
  }

  /** Redirect what is typed to [capture] until this is called again with
      [null]. */
  public void set_capture(TextCapture capture)
  {
    // Release the modifiers that were sent to the editor.
    if (capture != null)
      update_meta_state(Pointers.Modifiers.EMPTY);
    _capture = capture;
  }

  /** Handle a key while [_capture] is set. Returns [false] if the key should be
      handled normally. Keys that would act on the editor are ignored. */
  boolean capture_key(KeyValue key)
  {
    switch (key.getKind())
    {
      case Char: _capture.capture_text(String.valueOf(key.getChar())); return true;
      case String: _capture.capture_text(key.getString()); return true;
      case Editing:
        switch (key.getEditing())
        {
          case SPACE_BAR: _capture.capture_text(" "); break;
          case BACKSPACE: _capture.capture_backspace(); break;
          case DELETE_WORD: _capture.capture_clear(); break;
          default: break;
        }
        return true;
      case Keyevent:
        switch (key.getKeyevent())
        {
          case KeyEvent.KEYCODE_ENTER: _capture.capture_enter(); break;
          case KeyEvent.KEYCODE_DEL: _capture.capture_backspace(); break;
          case KeyEvent.KEYCODE_ESCAPE: _capture.capture_cancel(); break;
          default: break;
        }
        return true;
      case Event:
        if (key.getEvent() != KeyValue.Event.ACTION)
          return false;
        _capture.capture_enter();
        return true;
      case Slider:
      case Macro:
      case Stateful:
        return true;
      default: return false; // Modifiers and compose
    }
  }

  /** Selection has been updated. */
  public void selection_updated(int oldSelStart, int newSelStart, int newSelEnd)
  {
    if (newSelStart != _typedword._cursor || newSelStart != newSelEnd)
    {
      _auto_space_inserted = false;
      forget_statistics_context();
    }
    // Messaging apps clear the text after sending the message.
    if (oldSelStart > 0 && newSelStart == 0 && newSelEnd == 0)
      learn_last_sequence();
    _autocap.selection_updated(oldSelStart, newSelStart);
    _typedword.selection_updated(oldSelStart, newSelStart, newSelEnd);
  }

  /** A key is being pressed. There will not necessarily be a corresponding
      [key_up] event. */
  @Override
  public void key_down(KeyValue key, boolean isSwipe)
  {
    if (key == null || _capture != null)
      return;
    // Stop auto capitalisation when pressing some keys
    switch (key.getKind())
    {
      case Modifier:
        switch (key.getModifier())
        {
          case CTRL:
          case ALT:
          case META:
            _autocap.stop();
            break;
        }
        break;
      case Compose_pending:
        _autocap.stop();
        break;
      case Slider:
        // Don't wait for the next key_up and move the cursor right away. This
        // is called after the trigger distance have been travelled.
        handle_slider(key.getSlider(), key.getSliderRepeat(), true);
        break;
      default: break;
    }
  }

  @Override
  public void key_touched(TypingStats.Touch touch)
  {
    _next_touch = touch;
  }

  @Override
  public void key_repeated(KeyValue key, Pointers.Modifiers mods)
  {
    _repeating = true;
    try { key_up(key, mods); }
    finally { _repeating = false; }
  }

  /** A key has been released. */
  @Override
  public void key_up(KeyValue key, Pointers.Modifiers mods)
  {
    TypingStats.Touch touch = _next_touch;
    _next_touch = null;
    if (key == null)
      return;
    if (_capture != null && capture_key(key))
      return;
    _touch = touch;
    _next_last_action = LastAction.OTHER;
    Pointers.Modifiers old_mods = _mods;
    update_meta_state(mods);
    record_key(key);
    switch (key.getKind())
    {
      case Char: send_text(String.valueOf(key.getChar())); break;
      case String: send_text(key.getString()); break;
      case Event:
        if (key.getEvent() == KeyValue.Event.ACTION)
          learn_last_sequence();
        _recv.handle_event_key(key.getEvent());
        break;
      case Keyevent:
        if (key.getKeyevent() == KeyEvent.KEYCODE_ENTER)
          learn_last_sequence();
        else if (key.getKeyevent() == KeyEvent.KEYCODE_DEL)
          _sequence_word = null;
        send_key_down_up(key.getKeyevent()); break;
      case Modifier: break;
      case Editing: handle_editing_key(key.getEditing()); break;
      case Compose_pending: _recv.set_compose_pending(true); break;
      case Slider: handle_slider(key.getSlider(), key.getSliderRepeat(), false); break;
      case Macro: evaluate_macro(key.getMacro()); break;
      case Stateful: handle_stateful(key.getStateful()); break;
    }
    update_meta_state(old_mods);
    _last_action = _next_last_action;
    _touch = null;
  }

  /** Label under which a key or the character it enters is counted. [null] if
      it is not counted. Digits might be sensitive and are never counted. */
  static String statistics_label(KeyValue key)
  {
    if (key == null)
      return null;
    switch (key.getKind())
    {
      case Char: return statistics_label(String.valueOf(key.getChar()));
      case String: return statistics_label(key.getString());
      case Editing:
        switch (key.getEditing())
        {
          case SPACE_BAR: return "space";
          case BACKSPACE: return "backspace";
          default: return null;
        }
      case Keyevent:
        return (key.getKeyevent() == KeyEvent.KEYCODE_DEL) ? "backspace" : null;
      default: return null;
    }
  }

  static String statistics_label(String text)
  {
    if (text.length() == 0
        || text.codePointCount(0, text.length()) != 1)
      return null;
    int c = text.codePointAt(0);
    if (Character.isDigit(c))
      return null;
    if (c == ' ')
      return "space";
    return text.toLowerCase(Locale.ROOT);
  }

  /** The statistics, if they can be collected right now. */
  private TypingStats statistics()
  {
    if (_config == null || !_config.typing_statistics
        || !_config.editor_config.allow_statistics
        || _capture != null || _evaluating_macro)
      return null;
    return TypingStats.instance();
  }

  private void forget_statistics_context()
  {
    TypingStats stats = TypingStats.instance();
    if (stats != null)
      stats.forget_context();
  }

  private void count_statistics(String name)
  {
    TypingStats stats = statistics();
    if (stats != null)
      stats.count(name);
  }

  /** Record the press and the effects on the text that are not recorded where
      the text is sent. */
  private void record_key(KeyValue key)
  {
    TypingStats stats = statistics();
    if (stats == null)
      return;
    if (_touch != null)
      stats.tap(_touch);
    switch (key.getKind())
    {
      case Char:
      case String:
      case Modifier:
      case Compose_pending:
      case Macro:
        break; // Text is recorded by [send_text]
      case Editing:
        switch (key.getEditing())
        {
          case SPACE_BAR:
          case BACKSPACE:
            break; // Recorded by their handlers
          case DELETE_WORD:
            stats.count(TypingStats.DELETED_WORDS);
            stats.forget_context();
            break;
          default: stats.forget_context(); break;
        }
        break;
      case Keyevent:
        if (key.getKeyevent() == KeyEvent.KEYCODE_DEL)
          record_backspace();
        else
          stats.forget_context();
        break;
      default: stats.forget_context(); break;
    }
  }

  private void record_backspace()
  {
    TypingStats stats = statistics();
    if (stats == null)
      return;
    final int system_mods =
      KeyEvent.META_CTRL_ON | KeyEvent.META_ALT_ON | KeyEvent.META_META_ON;
    // Removing a selection or a whole word
    if (_typedword.is_selection_not_empty() || (_meta_state & system_mods) != 0)
      stats.forget_context();
    else
      stats.backspace();
  }

  /** Record a character entered by pressing a key. */
  private void record_text(String text, boolean auto_space_added)
  {
    TypingStats stats = statistics();
    if (stats == null)
      return;
    String label = statistics_label(text);
    if (_touch == null || label == null)
    {
      stats.forget_context();
      return;
    }
    stats.typed(label, _touch);
    if (auto_space_added)
      stats.auto_space();
  }

  @Override
  public void mods_changed(Pointers.Modifiers mods, Pointers.ShiftState shift_state)
  {
    if (_capture != null)
      return;
    update_meta_state(mods);
    Suggestions.CandidateCase candidate_case = candidate_case_for_shift(shift_state);
    if (_suggestions.set_candidate_case(candidate_case))
      refresh_suggestions();
  }

  static Suggestions.CandidateCase candidate_case_for_shift(
      Pointers.ShiftState shift_state)
  {
    switch (shift_state)
    {
      case SHIFTED: return Suggestions.CandidateCase.TITLE;
      case LOCKED: return Suggestions.CandidateCase.UPPER;
      default: return Suggestions.CandidateCase.DEFAULT;
    }
  }

  @Override
  public void suggestion_entered(String text)
  {
    boolean add_space = (_config == null || _config.suggestions_add_space)
      && !is_space_after_typed_word();
    learn_entered_suggestion(text);
    learn_sequence(text);
    replace_suggestion(add_space ? text + " " : text, false);
    count_statistics(TypingStats.SUGGESTIONS_PICKED);
    forget_statistics_context();
    last_replaced_word = null;
    last_replacement = null;
    _last_action = LastAction.OTHER;
    _next_last_action = LastAction.OTHER;
    _auto_space_inserted = add_space;
  }

  /** Whether the current word is already followed by a space. */
  private boolean is_space_after_typed_word()
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null)
      return false;
    int word_end = -_typedword.cursor_relative();
    CharSequence after = conn.getTextAfterCursor(word_end + 1, 0);
    return after != null && after.length() > word_end
      && after.charAt(word_end) == ' ';
  }

  private void replace_suggestion(String text, boolean undoable)
  {
    String old = _typedword.get();
    int cur_rel = _typedword.cursor_relative();
    replace_surrounding_text(old.length() + cur_rel, -cur_rel, text);
    if (undoable)
    {
      last_replaced_word = old;
      last_replacement = text;
      _next_last_action = LastAction.SUGGESTION_ENTERED;
    }
  }

  @Override
  public void candidate_entered(String text, Suggestions.CandidateType type)
  {
    if (type == Suggestions.CandidateType.NEXT_WORD)
      next_word_entered(text);
    else
      suggestion_entered(text);
  }

  public void next_word_entered(String text)
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null)
      return;
    learn_sequence(text);
    count_statistics(TypingStats.SUGGESTIONS_PICKED);
    conn.beginBatchEdit();
    try
    {
      send_text(text + " ", false);
    }
    finally
    {
      conn.endBatchEdit();
    }
    last_replaced_word = null;
    last_replacement = null;
    _last_action = LastAction.OTHER;
    _next_last_action = LastAction.OTHER;
    _auto_space_inserted = true;
  }

  @Override
  public void personal_candidate_removed(String text)
  {
    _suggestions.remove_personal_candidate(text);
  }

  @Override
  public String candidate_blocked(String text, Suggestions.CandidateType type)
  {
    String blocked = _suggestions.block_candidate(text, type);
    if (blocked != null)
      refresh_suggestions();
    return blocked;
  }

  @Override
  public void paste_from_clipboard_pane(String content)
  {
    send_text(content);
  }

  @Override
  public void currently_typed_word(String word, boolean sentence_start)
  {
    _suggestions.currently_typed_word(word, sentence_start);
  }

  @Override
  public void currently_typed_word(String word, boolean sentence_start,
      List<String> preceding_words)
  {
    update_language();
    _suggestions.currently_typed_word(word, sentence_start, preceding_words);
  }

  /** Guess the language from the text before the cursor. */
  private void update_language()
  {
    if (_editing && _suggestions.set_language_context(
          _typedword.recent_words(TypingLanguages.CONTEXT_WORDS)))
      _recv.typing_language_changed();
  }

  /** Refresh the suggestions immediately after dictionary changed. */
  public void refresh_suggestions()
  {
    _suggestions.currently_typed_word(_typedword.get(),
        _typedword.sentence_start(), _typedword.preceding_words_for_next_word());
  }

  public void layout_changed(KeyboardData l)
  {
    _autocap.layout_changed(_config, l);
  }

  /** Update [_mods] to be consistent with the [mods], sending key events if
      needed. */
  void update_meta_state(Pointers.Modifiers mods)
  {
    // Released modifiers
    Iterator<KeyValue> it = _mods.diff(mods);
    while (it.hasNext())
      sendMetaKeyForModifier(it.next(), false);
    // Activated modifiers
    it = mods.diff(_mods);
    while (it.hasNext())
      sendMetaKeyForModifier(it.next(), true);
    _mods = mods;
  }

  // private void handleDelKey(int before, int after)
  // {
  //  CharSequence selection = getCurrentInputConnection().getSelectedText(0);

  //  if (selection != null && selection.length() > 0)
  //  getCurrentInputConnection().commitText("", 1);
  //  else
  //  getCurrentInputConnection().deleteSurroundingText(before, after);
  // }

  void sendMetaKey(int eventCode, int meta_flags, boolean down)
  {
    if (down)
    {
      _meta_state = _meta_state | meta_flags;
      send_keyevent(KeyEvent.ACTION_DOWN, eventCode, _meta_state);
    }
    else
    {
      send_keyevent(KeyEvent.ACTION_UP, eventCode, _meta_state);
      _meta_state = _meta_state & ~meta_flags;
    }
  }

  void sendMetaKeyForModifier(KeyValue kv, boolean down)
  {
    switch (kv.getKind())
    {
      case Modifier:
        switch (kv.getModifier())
        {
          case CTRL:
            sendMetaKey(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.META_CTRL_LEFT_ON | KeyEvent.META_CTRL_ON, down);
            break;
          case ALT:
            sendMetaKey(KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.META_ALT_LEFT_ON | KeyEvent.META_ALT_ON, down);
            break;
          case SHIFT:
            sendMetaKey(KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.META_SHIFT_LEFT_ON | KeyEvent.META_SHIFT_ON, down);
            break;
          case META:
            sendMetaKey(KeyEvent.KEYCODE_META_LEFT, KeyEvent.META_META_LEFT_ON | KeyEvent.META_META_ON, down);
            break;
          default:
            break;
        }
        break;
    }
  }

  void send_key_down_up(int keyCode)
  {
    send_key_down_up(keyCode, _meta_state);
  }

  /** Ignores currently pressed system modifiers. */
  void send_key_down_up(int keyCode, int metaState)
  {
    send_keyevent(KeyEvent.ACTION_DOWN, keyCode, metaState);
    send_keyevent(KeyEvent.ACTION_UP, keyCode, metaState);
  }

  void send_keyevent(int eventAction, int eventCode, int metaState)
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null)
      return;
    conn.sendKeyEvent(new SentKeyEvent(eventAction, eventCode, metaState));
    if (eventAction == KeyEvent.ACTION_UP)
    {
      _autocap.event_sent(eventCode, metaState);
      _typedword.event_sent(eventCode, metaState);
    }
  }

  static class SentKeyEvent extends KeyEvent
  {
    final int action;
    final int code;

    SentKeyEvent(int action, int code, int metaState)
    {
      super(1, 1, action, code, 0, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD,
          0, KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE);
      this.action = action;
      this.code = code;
    }
  }

  void send_text(String text)
  {
    refresh_typing_config_from_config();
    boolean auto_space = !_evaluating_macro && should_auto_space_after_punctuation(
        _auto_space_after_punct, _no_auto_space_after_punct, text);
    send_text(text, auto_space);
  }

  /** Sends text using the caller's current auto-space eligibility. */
  void send_text(String text, boolean auto_space)
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null)
      return;
    if (!_evaluating_macro && should_remove_auto_space(_auto_space_inserted, text))
    {
      CharSequence before = conn.getTextBeforeCursor(1, 0);
      if (before != null && before.length() == 1 && before.charAt(0) == ' ')
      {
        replace_surrounding_text(1, 0, "");
        TypingStats stats = statistics();
        if (stats != null)
          stats.remove_auto_space();
      }
      _auto_space_inserted = false;
    }
    if (auto_space && !is_number_separator(conn.getTextBeforeCursor(1, 0), text))
    {
      CharSequence after = conn.getTextAfterCursor(1, 0);
      boolean has_next_space = after != null && after.length() > 0
        && Character.isWhitespace(after.charAt(0));
      String output = auto_space_text(text, has_next_space);
      learn_typed_word(text);
      if (_autocap._enabled) _autocap.typed(output);
      _typedword.typed(output);
      conn.commitText(output, 1);
      _auto_space_inserted = !has_next_space;
      record_text(text, !has_next_space);
      return;
    }
    learn_typed_word(text);
    if (_autocap._enabled) _autocap.typed(text);
    _typedword.typed(text);
    conn.commitText(text, 1);
    _auto_space_inserted = false;
    record_text(text, false);
  }

  void replace_surrounding_text(int remove_before, int remove_after,
      String new_text)
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null)
      return;
    conn.beginBatchEdit();
    conn.deleteSurroundingText(remove_before, remove_after);
    conn.commitText(new_text, 1);
    _typedword.remove_surrounding_text(remove_before, remove_after);
    _typedword.typed(new_text);
    conn.endBatchEdit();
  }

  /** See {!InputConnection.performContextMenuAction}. */
  void send_context_menu_action(int id)
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null)
      return;
    conn.performContextMenuAction(id);
  }

  @SuppressLint("InlinedApi")
  void handle_editing_key(KeyValue.Editing ev)
  {
    switch (ev)
    {
      case COPY: if(_typedword.is_selection_not_empty()) send_context_menu_action(android.R.id.copy); break;
      case PASTE: send_context_menu_action(android.R.id.paste); break;
      case CUT: if(_typedword.is_selection_not_empty()) send_context_menu_action(android.R.id.cut); break;
      case SELECT_ALL: send_context_menu_action(android.R.id.selectAll); break;
      case SHARE: send_context_menu_action(android.R.id.shareText); break;
      case PASTE_PLAIN: send_context_menu_action(android.R.id.pasteAsPlainText); break;
      case UNDO: send_context_menu_action(android.R.id.undo); break;
      case REDO: send_context_menu_action(android.R.id.redo); break;
      case REPLACE: send_context_menu_action(android.R.id.replaceText); break;
      case ASSIST: send_context_menu_action(android.R.id.textAssist); break;
      case AUTOFILL: send_context_menu_action(android.R.id.autofill); break;
      case DELETE_WORD: _sequence_word = null; send_key_down_up(KeyEvent.KEYCODE_DEL, KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON); break;
      case FORWARD_DELETE_WORD: send_key_down_up(KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON); break;
      case SELECTION_CANCEL: cancel_selection(); break;
      case SPACE_BAR: handle_space_bar(); break;
      case BACKSPACE: handle_backspace(); break;
    }
  }

  static ExtractedTextRequest _move_cursor_req = null;

  /** Query the cursor position. The extracted text is empty. Returns [null] if
      the editor doesn't support this operation. */
  ExtractedText get_cursor_pos(InputConnection conn)
  {
    if (_move_cursor_req == null)
    {
      _move_cursor_req = new ExtractedTextRequest();
      _move_cursor_req.hintMaxChars = 0;
    }
    return conn.getExtractedText(_move_cursor_req, 0);
  }

  /** [r] might be negative, in which case the direction is reversed. */
  void handle_slider(KeyValue.Slider s, int r, boolean key_down)
  {
    switch (s)
    {
      case Cursor_left: move_cursor(-r); break;
      case Cursor_right: move_cursor(r); break;
      case Cursor_up: move_cursor_vertical(-r); break;
      case Cursor_down: move_cursor_vertical(r); break;
      case Selection_cursor_left: move_cursor_sel(r, true, key_down); break;
      case Selection_cursor_right: move_cursor_sel(r, false, key_down); break;
    }
  }

  void handle_stateful(KeyValue.Stateful st)
  {
    switch (st)
    {
      case Complete_first:
        if (_suggestions.types[0] == Suggestions.CandidateType.COMPLETION)
          suggestion_entered(st.toString());
        break;
      case Complete_second:
        if (_suggestions.types[1] == Suggestions.CandidateType.COMPLETION)
          suggestion_entered(st.toString());
        break;
      case Complete_third:
        if (_suggestions.types[2] == Suggestions.CandidateType.COMPLETION)
          suggestion_entered(st.toString());
        break;
      case Complete_emoji:
        suggestion_entered(st.toString());
        break;
    }
  }

  /** Move the cursor right or left, if possible without sending key events.
      Unlike arrow keys, the selection is not removed even if shift is not on.
      Falls back to sending arrow keys events if the editor do not support
      moving the cursor or a modifier other than shift is pressed. */
  void move_cursor(int d)
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null)
      return;
    ExtractedText et = get_cursor_pos(conn);
    if (et != null && can_set_selection(conn))
    {
      int sel_start = et.selectionStart;
      int sel_end = et.selectionEnd;
      // Continue expanding the selection even if shift is not pressed
      if (sel_end != sel_start)
      {
        sel_end += d;
        if (sel_end == sel_start) // Avoid making the selection empty
          sel_end += d;
      }
      else
      {
        sel_end += d;
        // Leave 'sel_start' where it is if shift is pressed
        if ((_meta_state & KeyEvent.META_SHIFT_ON) == 0)
          sel_start = sel_end;
      }
      if (conn.setSelection(sel_start, sel_end))
        return; // Fallback to sending key events if [setSelection] failed
    }
    move_cursor_fallback(d);
  }

  /** Move one of the two side of a selection. If [sel_left] is true, the left
      position is moved, otherwise the right position is moved. */
  void move_cursor_sel(int d, boolean sel_left, boolean key_down)
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null)
      return;
    ExtractedText et = get_cursor_pos(conn);
    if (et != null && can_set_selection(conn))
    {
      int sel_start = et.selectionStart;
      int sel_end = et.selectionEnd;
      // Reorder the selection when the slider has just been pressed. The
      // selection might have been reversed if one end crossed the other end
      // with a previous slider.
      if (key_down && sel_start > sel_end)
      {
        sel_start = et.selectionEnd;
        sel_end = et.selectionStart;
      }
      do
      {
        if (sel_left)
          sel_start += d;
        else
          sel_end += d;
        // Move the cursor twice if moving it once would make the selection
        // empty and stop selection mode.
      } while (sel_start == sel_end);
      if (conn.setSelection(sel_start, sel_end))
        return; // Fallback to sending key events if [setSelection] failed
    }
    move_cursor_fallback(d);
  }

  /** Returns whether the selection can be set using [conn.setSelection()].
      This can happen on Termux or when system modifiers are activated for
      example. */
  boolean can_set_selection(InputConnection conn)
  {
    final int system_mods =
      KeyEvent.META_CTRL_ON | KeyEvent.META_ALT_ON | KeyEvent.META_META_ON;
    return !_move_cursor_force_fallback && (_meta_state & system_mods) == 0;
  }

  void move_cursor_fallback(int d)
  {
    if (d < 0)
      send_key_down_up_repeat(KeyEvent.KEYCODE_DPAD_LEFT, -d);
    else
      send_key_down_up_repeat(KeyEvent.KEYCODE_DPAD_RIGHT, d);
  }

  /** Move the cursor up and down. This sends UP and DOWN key events that might
      make the focus exit the text box. */
  void move_cursor_vertical(int d)
  {
    if (d < 0)
      send_key_down_up_repeat(KeyEvent.KEYCODE_DPAD_UP, -d);
    else
      send_key_down_up_repeat(KeyEvent.KEYCODE_DPAD_DOWN, d);
  }

  void evaluate_macro(KeyValue[] keys)
  {
    if (keys.length == 0)
      return;
    // Ignore modifiers that are activated at the time the macro is evaluated
    mods_changed(Pointers.Modifiers.EMPTY, Pointers.ShiftState.OFF);
    evaluate_macro_loop(keys, 0, Pointers.Modifiers.EMPTY, _autocap.pause());
  }

  /** Evaluate the macro asynchronously to make sure event are processed in the
      right order. */
  void evaluate_macro_loop(final KeyValue[] keys, int i, Pointers.Modifiers mods, final boolean autocap_paused)
  {
    boolean should_delay = false;
    KeyValue kv = KeyModifier.modify_no_modmap(keys[i], mods);
    if (kv != null)
    {
      if (kv.hasFlagsAny(KeyValue.FLAG_LATCH))
      {
        // Non-special latchable keys clear latched modifiers
        if (!kv.hasFlagsAny(KeyValue.FLAG_SPECIAL))
          mods = Pointers.Modifiers.EMPTY;
        mods = mods.with_extra_mod(kv);
      }
      else
      {
        _evaluating_macro = true;
        try
        {
          key_down(kv, false);
          key_up(kv, mods);
        }
        finally { _evaluating_macro = false; }
        mods = Pointers.Modifiers.EMPTY;
      }
      should_delay = wait_after_macro_key(kv);
    }
    i++;
    if (i >= keys.length) // Stop looping
    {
      _autocap.unpause(autocap_paused);
    }
    else if (should_delay)
    {
      // Add a delay before sending the next key to avoid race conditions
      // causing keys to be handled in the wrong order. Notably, KeyEvent keys
      // handling is scheduled differently than the other edit functions.
      final int i_ = i;
      final Pointers.Modifiers mods_ = mods;
      _recv.getHandler().postDelayed(new Runnable() {
        public void run()
        {
          evaluate_macro_loop(keys, i_, mods_, autocap_paused);
        }
      }, 1000/30);
    }
    else
      evaluate_macro_loop(keys, i, mods, autocap_paused);
  }

  boolean wait_after_macro_key(KeyValue kv)
  {
    switch (kv.getKind())
    {
      case Keyevent:
      case Editing:
      case Event:
        return true;
      case Slider:
        return _move_cursor_force_fallback;
      default:
        return false;
    }
  }

  /** Repeat calls to [send_key_down_up]. */
  void send_key_down_up_repeat(int event_code, int repeat)
  {
    while (repeat-- > 0)
      send_key_down_up(event_code);
  }

  void cancel_selection()
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null)
      return;
    ExtractedText et = get_cursor_pos(conn);
    if (et == null) return;
    final int curs = et.selectionStart;
    // Notify the receiver as Android's [onUpdateSelection] is not triggered.
    if (conn.setSelection(curs, curs))
      _recv.selection_state_changed(false);
  }

  /** The word that was replaced by a suggestion when the last action was to
      enter a suggestion (with the space bar or the candidates view) or [null]
      otherwise. */
  String last_replaced_word = null;
  /** Text entered in place of [last_replaced_word], that should be replaced by
      backspace. Might be [null]. */
  String last_replacement = null;

  /** Implement autocorrect when enabled in the settings. */
  void handle_space_bar()
  {
    if (is_redundant_space())
    {
      _auto_space_inserted = false;
      // Pressing space cleared the automatic shift, compute it again.
      if (_autocap._enabled) _autocap.typed("");
    }
    else if (!should_autocomplete_space(_learn_undone_autocomplete))
    {
      send_text(" ");
      _learn_undone_autocomplete = false;
    }
    else if (_space_bar_auto_complete && _suggestions.count > 0
        && _suggestions.types[0] == Suggestions.CandidateType.COMPLETION
        && _suggestions.can_replace_typed_word()
        && changes_typed_word(_suggestions.suggestions[0], _typedword.get())
        && !_typedword.is_selection_not_empty()
        && _typedword.cursor_relative() == 0
        // Words of one letter are only completed explicitly.
        && _typedword.get().length() != 1)
    {
      learn_sequence(_suggestions.suggestions[0]);
      replace_suggestion(_suggestions.suggestions[0] + " ", true);
      _auto_space_inserted = true;
      count_statistics(TypingStats.AUTOCORRECTIONS);
      forget_statistics_context();
    }
    else if (can_enter_next_word())
    {
      String word = _suggestions.suggestions[0];
      next_word_entered(word);
      // Backspace removes the word.
      last_replaced_word = "";
      last_replacement = word + " ";
      _next_last_action = LastAction.SUGGESTION_ENTERED;
    }
    else
      send_text(" ");
  }

  /** Whether the space bar enters the suggested next word. This is the case
      when a second space would be typed after a word. */
  private boolean can_enter_next_word()
  {
    if (!_space_bar_auto_complete || _repeating || _evaluating_macro
        || _suggestions.count == 0
        || _suggestions.types[0] != Suggestions.CandidateType.NEXT_WORD
        || _typedword.get().length() > 0 || _typedword.sentence_start()
        || _typedword.is_selection_not_empty() || !is_text_before_cursor(" "))
      return false;
    CharSequence after =
      _recv.getCurrentInputConnection().getTextAfterCursor(1, 0);
    return after == null || after.length() == 0
      || Character.isWhitespace(after.charAt(0));
  }

  /** Whether a space was just inserted automatically and pressing the space
      bar shouldn't insert an other. This doesn't concern autocorrect, for which
      the space was typed by the user. */
  boolean is_redundant_space()
  {
    return _auto_space_inserted && !_evaluating_macro
      && _last_action != LastAction.SUGGESTION_ENTERED
      && is_text_before_cursor(" ");
  }

  boolean is_text_before_cursor(String text)
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null)
      return false;
    CharSequence before = conn.getTextBeforeCursor(text.length(), 0);
    return before != null && text.contentEquals(before);
  }

  /** Undo the last autocorrect. */
  void handle_backspace()
  {
    _sequence_word = null;
    _auto_space_inserted = false;
    if (_last_action == LastAction.SUGGESTION_ENTERED
        && last_replaced_word != null && last_replacement != null
        // The cursor might have moved or the text changed since.
        && is_text_before_cursor(last_replacement))
    {
      replace_surrounding_text(last_replacement.length(), 0, last_replaced_word);
      // Nothing was typed if the next word was entered.
      if (last_replaced_word.length() > 0)
      {
        _learn_undone_autocomplete = true;
        count_statistics(TypingStats.AUTOCORRECTIONS_UNDONE);
      }
      last_replaced_word = null;
      forget_statistics_context();
    }
    else
    {
      record_backspace();
      if (!remove_emoji_sequence())
        send_key_down_up(KeyEvent.KEYCODE_DEL);
    }
  }

  /** Remove the emoji before the cursor at once if it's made of several code
      points. Returns [false] if nothing was removed. */
  boolean remove_emoji_sequence()
  {
    InputConnection conn = _recv.getCurrentInputConnection();
    if (conn == null || _meta_state != 0 || _move_cursor_force_fallback
        || _typedword.is_selection_not_empty()
        // Avoid querying the editor while correcting a word.
        || (_typedword.get().length() > 0 && _typedword.cursor_relative() == 0))
      return false;
    CharSequence before =
      conn.getTextBeforeCursor(EmojiSequence.MAX_LENGTH, 0);
    int length = (before == null) ? 0 : EmojiSequence.length_at_end(before);
    if (length == 0 || !conn.deleteSurroundingText(length, 0))
      return false;
    _autocap.event_sent(KeyEvent.KEYCODE_DEL, 0);
    _typedword.remove_surrounding_text(length, 0);
    return true;
  }

  /** See [set_capture]. */
  public static interface TextCapture
  {
    public void capture_text(String text);
    public void capture_backspace();
    public void capture_clear();
    public void capture_enter();
    public void capture_cancel();
  }

  public static interface IReceiver extends Suggestions.Callback
  {
    public void handle_event_key(KeyValue.Event ev);
    public void set_shift_state(boolean state, boolean lock);
    public void set_compose_pending(boolean pending);
    public void selection_state_changed(boolean selection_is_ongoing);
    public InputConnection getCurrentInputConnection();
    public Handler getHandler();
    /** The language being typed changed, see [Suggestions.set_languages]. */
    public default void typing_language_changed() {}
  }

  class Autocapitalisation_callback implements Autocapitalisation.Callback
  {
    @Override
    public void update_shift_state(boolean should_enable, boolean should_disable)
    {
      if (should_enable)
        _recv.set_shift_state(true, false);
      else if (should_disable)
        _recv.set_shift_state(false, false);
    }
  }

  void learn_typed_word(String delimiter)
  {
    if (delimiter.length() > 0
        && !CurrentlyTypedWord.is_word_char(delimiter.codePointAt(0)))
      learn_sequence(_typedword.get());
    refresh_typing_config_from_config();
    if (_config != null && !_config.editor_config.allow_learning)
    {
      _learn_undone_autocomplete = false;
      return;
    }
    String word = _typedword.get();
    // The user insisted on this word if autocomplete was undone.
    learn_word(UserDictionary.instance(), _user_dictionary_enabled,
        _learn_undone_autocomplete ? is_suggested_as_typed(word)
          : is_in_main_dictionary(word),
        word, delimiter, _learn_undone_autocomplete);
    _learn_undone_autocomplete = false;
  }

  /** [word] is being entered in place of the typed word. It is learned later in
      case it's corrected with backspace or if autocomplete is undone. Must be
      called before the text is changed. */
  void learn_sequence(String word)
  {
    if (word.length() == 0 || _evaluating_macro)
      return;
    commit_sequence();
    _sequence_previous = _typedword.previous_word();
    _sequence_word = (_sequence_previous == null) ? null : word;
  }

  /** No separator is typed after the last word of a message. */
  void learn_last_sequence()
  {
    learn_sequence(_typedword.get());
    commit_sequence();
  }

  void commit_sequence()
  {
    String word = _sequence_word;
    _sequence_word = null;
    if (word == null || _config == null || !_config.editor_config.allow_learning
        || !_config.use_word_sequences())
      return;
    WordSequences sequences = WordSequences.instance();
    UserDictionary dictionary = UserDictionary.instance();
    if (sequences != null)
      sequences.record(_sequence_previous, word, is_in_main_dictionary(word)
          || (dictionary != null && dictionary.contains(word)));
  }

  /** The user tapped a suggestion. Must be called before the typed word is
      replaced. Tapping the word exactly as it was typed confirms that it's not
      a typo. */
  void learn_entered_suggestion(String text)
  {
    refresh_typing_config_from_config();
    UserDictionary dictionary = UserDictionary.instance();
    if (dictionary == null
        || (_config != null && !_config.editor_config.allow_learning))
      return;
    if (dictionary.contains(text) || text.equalsIgnoreCase(_typedword.get()))
      learn_word(dictionary, _user_dictionary_enabled,
          is_in_main_dictionary(text), text, " ", true);
  }

  /** Whether the main dictionaries have [word] with the same case. Otherwise, it
      must be learned when the user insists on it, even if the dictionary knows
      it with an other case. Capitalized words are not considered, they might
      start a sentence. */
  boolean is_suggested_as_typed(String word)
  {
    if (word.length() == 0 || Character.isUpperCase(word.codePointAt(0)))
      return is_in_main_dictionary(word);
    return _suggestions.knows_exactly(word);
  }

  boolean is_in_main_dictionary(String word)
  {
    return dictionary_knows_word(new WordLookup()
    {
      public boolean found(String candidate) { return _suggestions.knows(candidate); }
    }, word);
  }

  /** Refreshes typing options when the active keyboard configuration changes. */
  void refresh_typing_config(boolean auto_space_after_punct,
      boolean no_auto_space_after_punct, boolean user_dictionary_enabled)
  {
    _auto_space_after_punct = auto_space_after_punct;
    _no_auto_space_after_punct = no_auto_space_after_punct;
    _user_dictionary_enabled = user_dictionary_enabled;
  }

  void refresh_typing_config_from_config()
  {
    if (_config != null)
      refresh_typing_config(_config.auto_space_after_punct,
          _config.editor_config.no_auto_space_after_punct,
          _config.user_dictionary_enabled);
  }

  static boolean is_auto_spacing_punctuation(String text)
  {
    return text.length() == 1 && ".!?;,:".indexOf(text.charAt(0)) >= 0;
  }

  static boolean should_auto_space_after_punctuation(boolean enabled,
      boolean editor_excluded, String text)
  {
    return enabled && !editor_excluded && is_auto_spacing_punctuation(text);
  }

  /** Whether [text] might be part of a number or a time, eg. "3.14". */
  static boolean is_number_separator(CharSequence before, String text)
  {
    return before != null && before.length() > 0
      && Character.isDigit(before.charAt(before.length() - 1))
      && text.length() == 1 && ".,:".indexOf(text.charAt(0)) >= 0;
  }

  static boolean should_remove_auto_space(boolean automatic_space, String text)
  {
    return automatic_space && is_auto_spacing_punctuation(text);
  }

  static String auto_space_text(String punctuation, boolean next_is_space)
  {
    return next_is_space ? punctuation : punctuation + " ";
  }

  static boolean should_learn_word(boolean enabled, boolean known, String word,
      String delimiter)
  {
    if (!enabled || known || word.length() < 3 || delimiter.length() == 0
        || Character.isLetter(delimiter.codePointAt(0)))
      return false;
    for (int i = 0; i < word.length();)
    {
      int c = word.codePointAt(i);
      if (!Character.isLetter(c)) return false;
      i += Character.charCount(c);
    }
    return true;
  }

  static boolean dictionary_knows_word(WordLookup dictionary, String word)
  {
    if (word.length() == 0)
      return false;
    return dictionary.found(word)
      || dictionary.found(Suggestions.alternate_first_character(word));
  }

  static interface WordLookup
  {
    public boolean found(String word);
  }

  /** Record that [word] was used. [known] is whether it is in the main
      dictionary, in which case it isn't added to the personal dictionary.
      Returns [true] if the word was added. */
  static boolean learn_word(UserDictionary dictionary, boolean enabled,
      boolean known, String word, String delimiter, boolean confirmed)
  {
    if (dictionary == null)
      return false;
    boolean ignored = known && !dictionary.contains(word);
    return should_learn_word(enabled, ignored, word, delimiter)
      && dictionary.record_use(word, confirmed);
  }

  static boolean should_learn_after_autocomplete_undo(boolean undone,
      String word, String delimiter)
  {
    return undone && should_learn_word(true, false, word, delimiter);
  }

  static boolean should_autocomplete_space(boolean undone_autocomplete)
  {
    return !undone_autocomplete;
  }

  static boolean changes_typed_word(String candidate, String typed_word)
  {
    return candidate != null && !candidate.equals(typed_word);
  }

  public static enum LastAction
  {
    SUGGESTION_ENTERED,
    OTHER
  }
}
