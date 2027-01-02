package juloo.keyboard2;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.AssetManager;
import android.graphics.drawable.Drawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build.VERSION;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.text.InputType;
import android.util.Log;
import android.util.LogPrinter;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.view.inputmethod.InlineSuggestionsResponse;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.io.File;
import java.io.IOException;
import juloo.cdict.Cdict;
import juloo.keyboard2.dict.AppLanguages;
import juloo.keyboard2.dict.Dictionaries;
import juloo.keyboard2.dict.DictionariesActivity;
import juloo.keyboard2.dict.DictionarySwitcher;
import juloo.keyboard2.prefs.TypingLanguagesPreference;
import juloo.keyboard2.stats.TypingStats;
import juloo.keyboard2.suggestions.CandidatesView;
import juloo.keyboard2.suggestions.InlineAutofillView;
import juloo.keyboard2.suggestions.BlockedWords;
import juloo.keyboard2.suggestions.Suggestions;
import juloo.keyboard2.suggestions.TypingLanguages;
import juloo.keyboard2.suggestions.UserDictionary;
import juloo.keyboard2.suggestions.WordSequences;
import juloo.keyboard2.prediction.EditorPredictionPolicy;
import juloo.keyboard2.prediction.ProductionPredictionPack;
import juloo.keyboard2.prediction.LatinimeDictionary;
import juloo.keyboard2.prediction.PredictionCandidate;
import juloo.keyboard2.prediction.PredictionEngine;
import juloo.keyboard2.prediction.PredictionEngineController;
import juloo.keyboard2.prediction.PredictionRequest;
import juloo.keyboard2.prediction.PredictionSessionController;

public class Keyboard2 extends InputMethodService
  implements SharedPreferences.OnSharedPreferenceChangeListener,
             EmojiSearchView.Callback
{
  /** The view containing the keyboard and candidates view. */
  private ViewGroup _keyboard_container_view;
  private Keyboard2View _keyboard_layout_view;
  private CandidatesView _candidates_view;
  private InlineAutofillView _inline_autofill_view;
  private EmojiSearchView _emoji_search_view;
  private boolean _emoji_search_active = false;
  private Suggestions _suggestions;
  private KeyEventHandler _keyeventhandler;
  private final PredictionSessionController _prediction_session =
      new PredictionSessionController();
  /** Installed prediction dictionaries by language tag. Values are [null] for
      languages that are not supported. */
  private final Map<String, File> _prediction_files = new HashMap<String, File>();
  /** Incremented when the result of a pending installation becomes obsolete. */
  private int _prediction_generation = 0;
  private final ExecutorService _prediction_executor =
      Executors.newSingleThreadExecutor();
  /** Guess the language typed in the current editor. [null] unless several
      languages are typed at the same time. */
  private TypingLanguages _typing_languages = null;
  private int _typing_languages_layout;
  /** [null] until needed. */
  private AppLanguages _app_languages = null;
  /** Installed and current locales. */
  private Dictionaries _dictionaries;
  private ViewGroup _emojiPane = null;
  private ViewGroup _clipboard_pane = null;
  private Handler _handler;

  private Config _config;

  private FoldStateTracker _foldStateTracker;

  void set_layout(KeyboardData l)
  {
    _keyboard_layout_view.setKeyboard(l);
    _suggestions.set_keyboard(l);
    _keyeventhandler.layout_changed(l);
  }

  void incrTextLayout(int delta)
  {
    _config.incr_current_layout(delta);
    // The active dictionary depends on the current layout.
    refresh_current_dictionary();
    refresh_candidates_view();
    set_layout(_config.current_layout());
    refresh_predictions();
  }

  void setSpecialLayout(KeyboardData l)
  {
    _config.set_special_layout(l);
    set_layout(l);
  }

  @Override
  public void onCreate()
  {
    super.onCreate();
    SharedPreferences prefs = DirectBootAwarePreferences.get_shared_preferences(this);
    _handler = new Handler(getMainLooper());
    _foldStateTracker = new FoldStateTracker(this);
    _dictionaries = Dictionaries.instance(this);
    Config.initGlobalConfig(prefs, getResources(),
        _foldStateTracker.isUnfolded(), _dictionaries);
    _config = Config.globalConfig();
    UserDictionary.init(this);
    BlockedWords.init(this);
    Receiver recvr = this.new Receiver();
    _suggestions = new Suggestions(recvr, _config);
    _keyeventhandler = new KeyEventHandler(_config, recvr, _suggestions);
    KeyValue.Stateful._handler = recvr;
    _config.handler = _keyeventhandler;
    prefs.registerOnSharedPreferenceChangeListener(this);
    Logs.set_debug_logs(getResources().getBoolean(R.bool.debug_logs));
    refreshSubtypeImm();
    create_keyboard_view();
    ClipboardHistoryService.on_startup(this, _keyeventhandler);
    _foldStateTracker.setChangedCallback(() -> { refresh_config(); });
  }

  @Override
  public void onDestroy() {
    _prediction_generation++;
    _prediction_executor.shutdown();
    DirectBootAwarePreferences.get_shared_preferences(this)
      .unregisterOnSharedPreferenceChangeListener(this);
    _prediction_session.close();
    super.onDestroy();

    _foldStateTracker.close();
  }

  private void create_keyboard_view()
  {
    _keyboard_container_view = (ViewGroup)inflate_view(R.layout.keyboard);
    _keyboard_layout_view = (Keyboard2View)_keyboard_container_view.findViewById(R.id.keyboard_view);
    _candidates_view = (CandidatesView)_keyboard_container_view.findViewById(R.id.candidates_view);
    _candidates_view.set_dictionary_switch_listener(() -> switch_dictionary());
    _inline_autofill_view = (InlineAutofillView)_keyboard_container_view.findViewById(R.id.inline_autofill_view);
    _emoji_search_view = (EmojiSearchView)_keyboard_container_view.findViewById(R.id.emoji_search_view);
  }

  InputMethodManager get_imm()
  {
    return (InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
  }

  private void refreshSubtypeImm()
  {
    _config.refresh_device_locale(getResources(), DeviceLocales.load(this));
  }

  private void refresh_current_dictionary()
  {
    _config.should_show_dictionary_switch =
      (_config.device_locales.installed.size() > 0);
    Set<String> installed = _dictionaries.get_installed();
    String dict_name = _dictionaries.get_selected(_config);
    // The selected dictionary might have been uninstalled.
    if (dict_name == null || !installed.contains(dict_name))
    {
      dict_name = (_config.device_locales.default_ != null) ?
        _config.device_locales.default_.dictionary : null;
      // The user chose other languages than the one of the device.
      if (_config.typing_languages.size() >= 2
          && !_config.typing_languages.contains(dict_name))
        for (String name : new TreeSet<String>(installed))
          if (_config.typing_languages.contains(name))
          {
            dict_name = name;
            break;
          }
    }
    dict_name = refresh_typing_languages(dict_name);
    _dictionaries.set_current_dictionary(_config, dict_name);
  }

  /** Returns the dictionary to use instead of the [selected] one when several
      languages are typed at the same time. */
  private String refresh_typing_languages(String selected)
  {
    Map<String, Cdict> dicts = (selected == null || !_config.suggestions) ? null :
      _dictionaries.load_together(_config.typing_languages, selected);
    int layout = _config.current_layout_index();
    if (dicts == null)
      _typing_languages = null;
    // Otherwise, continue with the language that was recognized.
    else if (_typing_languages == null || _typing_languages_layout != layout
        || !_typing_languages.names().equals(new ArrayList<String>(dicts.keySet())))
    {
      AppLanguages apps = app_languages();
      EditorInfo info = getCurrentInputEditorInfo();
      String last = (apps == null || info == null || info.packageName == null) ?
        null : apps.get(info.packageName, layout);
      _typing_languages = new TypingLanguages(dicts,
          (last != null && dicts.containsKey(last)) ? last : selected);
      _typing_languages_layout = layout;
    }
    _suggestions.set_languages(_typing_languages);
    return (_typing_languages == null) ? selected : _typing_languages.current();
  }

  /** [null] if the device is locked. */
  private AppLanguages app_languages()
  {
    if (_app_languages == null && UserDictionary.is_storage_unlocked(this))
      _app_languages = AppLanguages.load(this);
    return _app_languages;
  }

  private void remember_app_language()
  {
    EditorInfo info = getCurrentInputEditorInfo();
    AppLanguages apps = app_languages();
    if (apps != null && info != null && info.packageName != null
        && _config.editor_config.allow_learning)
      apps.set(info.packageName, _typing_languages_layout,
          _typing_languages.current());
  }

  /** Remember and apply the dictionary chosen by the user for the current
      context. */
  private void select_dictionary(String dict_name)
  {
    _dictionaries.set_selected(_config, dict_name);
    refresh_current_dictionary();
    if (_typing_languages != null)
    {
      _typing_languages.choose(dict_name);
      remember_app_language();
      refresh_current_dictionary();
    }
    refresh_candidates_view();
    refresh_predictions();
  }

  /** Switch to the other dictionary if exactly two are installed, open the
      dictionary switcher otherwise. */
  private void switch_dictionary()
  {
    String other = Dictionaries.other_dictionary(
        _dictionaries.get_installed(), _config.current_dictionary_name);
    if (other != null)
      select_dictionary(other);
    else
      _config.handler.key_up(KeyValue.getKeyByName("change_dictionary"),
          Pointers.Modifiers.EMPTY);
  }

  /** Must be called after the current dictionary changed. */
  private void refresh_predictions()
  {
    rebuild_prediction_controller(getCurrentInputEditorInfo());
    _keyeventhandler.refresh_suggestions();
  }

  /** Refresh the row above the keyboard, which shows either the emoji search,
      the autofill suggestions or the candidates view. */
  private void refresh_candidates_view()
  {
    boolean show_autofill = !_emoji_search_active
      && _inline_autofill_view.has_suggestions();
    if (show_autofill)
      _inline_autofill_view.refresh_config(_config);
    _inline_autofill_view.setVisibility(show_autofill ? View.VISIBLE : View.GONE);
    boolean should_show =
      !_emoji_search_active
      && !show_autofill
      && _config.suggestions
      && _config.editor_config.should_show_candidates_view
      && !_config.split_layout;
    if (should_show)
    {
      _candidates_view.refresh_config(_config);
      _keyeventhandler.refresh_suggestions();
    }
    _candidates_view.setVisibility(should_show ? View.VISIBLE : View.GONE);
  }

  private void start_emoji_search()
  {
    _emoji_search_active = true;
    _emoji_search_view.start(_config, this);
    _keyeventhandler.set_capture(_emoji_search_view);
    refresh_candidates_view();
    // Make sure that letters can be typed, even in a numeric field.
    _config.set_special_layout(null);
    _keyboard_layout_view.setKeyboard(_config.current_layout());
    setInputView(_keyboard_container_view);
  }

  private void stop_emoji_search()
  {
    if (!_emoji_search_active)
      return;
    _emoji_search_active = false;
    _keyeventhandler.set_capture(null);
    _emoji_search_view.stop();
    refresh_candidates_view();
    _keyeventhandler.refresh_suggestions();
    _config.refresh_special_layout(getResources());
    set_layout(_config.current_layout());
  }

  private EmojiGridView get_emoji_grid()
  {
    if (_emojiPane == null)
      _emojiPane = (ViewGroup)inflate_view(R.layout.emoji_pane);
    return (EmojiGridView)_emojiPane.findViewById(R.id.emoji_grid);
  }

  @Override
  public void emoji_search_picked(String emoji)
  {
    // Stop capturing before sending the emoji to the editor.
    stop_emoji_search();
    EmojiGridView grid = get_emoji_grid(); // Initializes [Emoji]
    Emoji e = Emoji.getEmojiByString(emoji);
    if (e != null)
      grid.enter_emoji(e);
  }

  @Override
  public void emoji_search_cancelled()
  {
    stop_emoji_search();
  }

  @TargetApi(30)
  @Override
  public InlineSuggestionsRequest onCreateInlineSuggestionsRequest(Bundle ui_extras)
  {
    return InlineAutofillView.create_request(this, _config);
  }

  /** Called with an empty response when the suggestions should be removed. */
  @TargetApi(30)
  @Override
  public boolean onInlineSuggestionsResponse(InlineSuggestionsResponse response)
  {
    _inline_autofill_view.set_suggestions(response.getInlineSuggestions(),
        () -> refresh_candidates_view());
    return true;
  }

  /** Might re-create the keyboard view. [set_layout()] and [setInputView()]
      must be called soon after. */
  private void refresh_config()
  {
    int prev_theme = _config.theme;
    ConfigPrefs.Emoji_style prev_emoji_style = _config.emoji_style;
    _config.refresh(getResources(), _foldStateTracker.isUnfolded(), _dictionaries);
    refresh_current_dictionary();
    BlockedWords.init(this);
    UserDictionary.init(this); // Might have failed before the device was unlocked
    // Refreshing the theme config requires re-creating the views
    if (prev_theme != _config.theme)
    {
      stop_emoji_search();
      create_keyboard_view();
      _emojiPane = null;
      _clipboard_pane = null;
      setInputView(_keyboard_container_view);
    }
    if (prev_emoji_style != _config.emoji_style)
      _emojiPane = null;
    // Set keyboard background opacity
    Drawable bg = _keyboard_container_view.getBackground().mutate();
    bg.setAlpha(_config.keyboardOpacity);
    _keyboard_container_view.setBackground(bg);
    _keyboard_layout_view.reset();
    refresh_candidates_view();
  }

  @Override
  public void onStartInputView(EditorInfo info, boolean restarting)
  {
    stop_emoji_search();
    if (!restarting)
      _typing_languages = null;
    _config.editor_config.refresh(info, getResources());
    refresh_config();
    _config.refresh_special_layout(getResources());
    set_layout(_config.current_layout());
    rebuild_prediction_controller(info);
    refresh_word_sequences(); // Might have failed before the device was unlocked
    load_typing_statistics();
    _keyeventhandler.started();
    setInputView(_keyboard_container_view);
    Logs.debug_startup_input_view(info, _config);
  }

  /** Language tag of the predictions to use for the given editor. Follows the
      current dictionary, or the subtype if no dictionary is in use. [null] if
      predictions are disabled. */
  private String prediction_language(EditorInfo info)
  {
    boolean enabled = _config.next_word_predictions_enabled;
    boolean input_allowed = info != null
      && EditorPredictionPolicy.allow_next_word(info.inputType);
    DeviceLocales.Loc locale = _config.device_locales.default_;
    String lang = (_config.current_dictionary_name != null) ?
      Dictionaries.language_tag(_config.current_dictionary_name) :
      (locale != null) ? locale.lang_tag : null;
    Logs.debug("NextWord: controller enabled=" + enabled
        + " inputAllowed=" + input_allowed
        + " languagePresent=" + (lang != null));
    return (enabled && input_allowed) ? lang : null;
  }

  private void rebuild_prediction_controller(EditorInfo info)
  {
    final int generation = ++_prediction_generation;
    set_prediction_controller(null);
    final String lang = prediction_language(info);
    if (lang == null)
      return;
    File known_file = _prediction_files.get(lang);
    // Packs are removed when they are updated or uninstalled.
    if (known_file != null && known_file.isFile())
    {
      set_prediction_controller(open_prediction_controller(lang));
      return;
    }
    // Finding the pack is slow, don't delay the keyboard.
    final AssetManager assets = getAssets();
    final File directory = ProductionPredictionPack.directory(this);
    _prediction_executor.execute(() -> {
      final File file;
      try
      {
        ProductionPredictionPack pack = ProductionPredictionPack.load(assets, lang);
        file = (pack == null) ? null : pack.find_installed(directory);
      }
      // A missing or invalid optional pack leaves this input session on legacy
      // behavior.
      catch (IOException | RuntimeException e) { return; }
      if (file == null) // Language not supported or not downloaded
        return;
      _handler.post(() -> {
        _prediction_files.put(lang, file);
        // Ignore if the editor or the language changed in the meantime.
        if (generation != _prediction_generation)
          return;
        set_prediction_controller(open_prediction_controller(lang));
        _keyeventhandler.refresh_suggestions();
      });
    });
  }

  private PredictionEngineController open_prediction_controller(String lang)
  {
    File file = _prediction_files.get(lang);
    try
    {
      return new PredictionEngineController(true, LatinimeDictionary.open(file),
          EMPTY_PREDICTION_ENGINE);
    }
    catch (IOException | RuntimeException e)
    {
      // It can be downloaded again.
      _prediction_files.remove(lang);
      file.delete();
      return null;
    }
  }

  private void set_prediction_controller(PredictionEngineController controller)
  {
    _prediction_session.replace(controller);
    if (controller != null)
      controller.reset_session();
    _suggestions.set_prediction_controller(controller);
  }

  private static final PredictionEngine EMPTY_PREDICTION_ENGINE = new PredictionEngine()
  {
    public List<PredictionCandidate> predict(PredictionRequest request)
    {
      return java.util.Collections.emptyList();
    }
    public void reset_session() {}
    public void close() {}
  };


  @Override
  public void setExtractViewShown(boolean shown){
      super.setExtractViewShown(false);
  }

  @Override
  public void setInputView(View v)
  {
    ViewParent parent = v.getParent();
    if (parent != null && parent instanceof ViewGroup)
      ((ViewGroup)parent).removeView(v);
    super.setInputView(v);
    updateSoftInputWindowLayoutParams();
    v.requestApplyInsets();
  }

  @Override
  public void updateFullscreenMode() {
    super.updateFullscreenMode();
    updateSoftInputWindowLayoutParams();
  }

  private void updateSoftInputWindowLayoutParams() {
    final Window window = getWindow().getWindow();
    // On API >= 35, Keyboard2View behaves as edge-to-edge
    // APIs 30 to 34 have visual artifact when edge-to-edge is enabled
    if (VERSION.SDK_INT >= 35)
    {
      WindowManager.LayoutParams wattrs = window.getAttributes();
      wattrs.layoutInDisplayCutoutMode =
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
      // Allow to draw behind system bars
      wattrs.setFitInsetsTypes(0);
      window.setDecorFitsSystemWindows(false);
    }
    updateLayoutHeightOf(window, ViewGroup.LayoutParams.MATCH_PARENT);
    final View inputArea = window.findViewById(android.R.id.inputArea);

    updateLayoutHeightOf(
            (View) inputArea.getParent(),
            isFullscreenMode()
                    ? ViewGroup.LayoutParams.MATCH_PARENT
                    : ViewGroup.LayoutParams.WRAP_CONTENT);
    updateLayoutGravityOf((View) inputArea.getParent(), Gravity.BOTTOM);

  }

  private static void updateLayoutHeightOf(final Window window, final int layoutHeight) {
    final WindowManager.LayoutParams params = window.getAttributes();
    if (params != null && params.height != layoutHeight) {
      params.height = layoutHeight;
      window.setAttributes(params);
    }
  }

  private static void updateLayoutHeightOf(final View view, final int layoutHeight) {
    final ViewGroup.LayoutParams params = view.getLayoutParams();
    if (params != null && params.height != layoutHeight) {
      params.height = layoutHeight;
      view.setLayoutParams(params);
    }
  }

  private static void updateLayoutGravityOf(final View view, final int layoutGravity) {
    final ViewGroup.LayoutParams lp = view.getLayoutParams();
    if (lp instanceof LinearLayout.LayoutParams) {
      final LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) lp;
      if (params.gravity != layoutGravity) {
        params.gravity = layoutGravity;
        view.setLayoutParams(params);
      }
    } else if (lp instanceof FrameLayout.LayoutParams) {
      final FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) lp;
      if (params.gravity != layoutGravity) {
        params.gravity = layoutGravity;
        view.setLayoutParams(params);
      }
    }
  }

  @Override
  public void onCurrentInputMethodSubtypeChanged(InputMethodSubtype subtype)
  {
    refreshSubtypeImm();
    refresh_current_dictionary();
    refresh_candidates_view();
    set_layout(_config.current_layout());
    refresh_predictions();
  }

  @Override
  public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd, int candidatesStart, int candidatesEnd)
  {
    super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
    _keyeventhandler.selection_updated(oldSelStart, newSelStart, newSelEnd);
    if ((oldSelStart == oldSelEnd) != (newSelStart == newSelEnd))
      _keyboard_layout_view.set_selection_state(newSelStart != newSelEnd);
  }

  @Override
  public void onFinishInputView(boolean finishingInput)
  {
    super.onFinishInputView(finishingInput);
    stop_emoji_search();
    _prediction_generation++;
    _prediction_session.finish();
    if (_suggestions != null)
      _suggestions.set_prediction_controller(null);
    _keyboard_layout_view.reset();
    _keyeventhandler.finished();
    save_learned_words();
  }

  /** Write what was learned from the user without delaying the keyboard. */
  private void save_learned_words()
  {
    final UserDictionary dictionary = UserDictionary.instance();
    final WordSequences sequences = WordSequences.instance();
    final TypingStats statistics = TypingStats.instance();
    final AppLanguages app_languages = _app_languages;
    Runnable save = () -> {
      if (app_languages != null)
        app_languages.flush();
      if (statistics != null)
        statistics.flush();
      if (dictionary != null)
        dictionary.flush();
      // The sequences might have been deleted in the meantime.
      if (sequences != null && sequences == WordSequences.instance())
        sequences.flush();
    };
    if (_prediction_executor.isShutdown()) // Called during [onDestroy]
      save.run();
    else
      _prediction_executor.execute(save);
  }

  private void load_typing_statistics()
  {
    if (_config.typing_statistics && TypingStats.instance() == null)
      _prediction_executor.execute(() -> TypingStats.load(this));
  }

  /** Load the word sequences or delete them if the option is turned off. */
  private void refresh_word_sequences()
  {
    final boolean enabled = _config.learn_word_sequences;
    if (enabled && WordSequences.instance() != null)
      return;
    _prediction_executor.execute(() -> {
      if (enabled)
        WordSequences.load(this);
      else
        WordSequences.delete(this);
    });
  }

  @Override
  public void onSharedPreferenceChanged(SharedPreferences _prefs, String _key)
  {
    refresh_config();
    if (_key.equals(TypingLanguagesPreference.KEY))
    {
      if (_config.typing_languages.size() < 2)
      {
        _app_languages = null;
        AppLanguages.delete(this);
      }
      refresh_predictions();
    }
    if (_key.equals("next_word_predictions_enabled"))
      rebuild_prediction_controller(getCurrentInputEditorInfo());
    if (_key.equals("learn_word_sequences"))
      refresh_word_sequences();
    if (_key.equals("typing_statistics"))
      load_typing_statistics();
    set_layout(_config.current_layout());
  }

  @Override
  public boolean onEvaluateFullscreenMode()
  {
    /* Entirely disable fullscreen mode. */
    return false;
  }

  @Override
  public boolean onEvaluateInputViewShown()
  {
    // Since Android 16, this method returns [false] for unknown reasons.
    if (super.onEvaluateInputViewShown())
      return true;
    if (getResources().getConfiguration().hardKeyboardHidden
        == Configuration.HARDKEYBOARDHIDDEN_NO
        && _config.physical_keyboard_behavior.equals(
          ConfigPrefs.Physical_keyboard_behavior.Hide))
    {
      Logs.debug("Physical keyboard is present");
      return false;
    }
    return true;
  }

  public void launch_dictionaries_activity()
  {
    start_activity(DictionariesActivity.class);
  }

  /** Called from [onClick] attributes. */
  public void launch_dictionaries_activity(View v)
  {
    launch_dictionaries_activity();
  }

  void start_activity(Class cls)
  {
    Intent intent = new Intent(this, cls);
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    startActivity(intent);
  }

  /** Not static */
  public class Receiver implements KeyEventHandler.IReceiver,
         KeyValue.Stateful.Symbol_provider, DictionarySwitcher.Callback
  {
    public void handle_event_key(KeyValue.Event ev)
    {
      switch (ev)
      {
        case CONFIG:
          start_activity(SettingsActivity.class);
          break;

        case SWITCH_TEXT:
          _config.set_special_layout(null);
          set_layout(_config.current_layout());
          break;

        case SWITCH_NUMERIC:
          setSpecialLayout(_config.load_numeric_layout(getResources()));
          break;

        case SWITCH_EMOJI:
          stop_emoji_search();
          get_emoji_grid();
          setInputView(_emojiPane);
          break;

        case SEARCH_EMOJI:
          start_emoji_search();
          break;

        case SWITCH_CLIPBOARD:
          stop_emoji_search();
          if (_clipboard_pane == null)
            _clipboard_pane = (ViewGroup)inflate_view(R.layout.clipboard_pane);
          setInputView(_clipboard_pane);
          break;

        case SWITCH_BACK_EMOJI:
        case SWITCH_BACK_CLIPBOARD:
          setInputView(_keyboard_container_view);
          break;

        case CHANGE_METHOD_PICKER:
          get_imm().showInputMethodPicker();
          break;

        case CHANGE_METHOD_PREV:
          if (VERSION.SDK_INT < 28)
            get_imm().switchToLastInputMethod(getConnectionToken());
          else
            switchToPreviousInputMethod();
          break;

        case CHANGE_METHOD_NEXT:
          if (VERSION.SDK_INT < 28)
            get_imm().switchToNextInputMethod(getConnectionToken(), false);
          else
            switchToNextInputMethod(false);
          break;

        case ACTION:
          InputConnection conn = getCurrentInputConnection();
          if (conn != null)
            conn.performEditorAction(_config.editor_config.actionId);
          break;

        case SWITCH_FORWARD:
          incrTextLayout(1);
          break;

        case SWITCH_BACKWARD:
          incrTextLayout(-1);
          break;

        case SWITCH_GREEKMATH:
          setSpecialLayout(_config.load_numpad(getResources(), R.xml.greekmath));
          break;

        case CAPS_LOCK:
          set_shift_state(true, true);
          break;

        case SWITCH_VOICE_TYPING:
          if (!VoiceImeSwitcher.switch_to_voice_ime(Keyboard2.this, get_imm(),
                Config.globalPrefs()))
            _config.shouldOfferVoiceTyping = false;
          break;

        case SWITCH_VOICE_TYPING_CHOOSER:
          VoiceImeSwitcher.choose_voice_ime(Keyboard2.this, get_imm(),
              Config.globalPrefs());
          break;

        case HIDE_SELF:
          Keyboard2.this.requestHideSelf(0);
          break;

        case CHANGE_DICTIONARY:
          new DictionarySwitcher(Keyboard2.this, _dictionaries, this).choose();
          break;
      }
    }

    public void set_shift_state(boolean state, boolean lock)
    {
      _keyboard_layout_view.set_shift_state(state, lock);
    }

    public void set_compose_pending(boolean pending)
    {
      _keyboard_layout_view.set_compose_pending(pending);
    }

    public void selection_state_changed(boolean selection_is_ongoing)
    {
      _keyboard_layout_view.set_selection_state(selection_is_ongoing);
    }

    public InputConnection getCurrentInputConnection()
    {
      return Keyboard2.this.getCurrentInputConnection();
    }

    public Handler getHandler()
    {
      return _handler;
    }

    public void typing_language_changed()
    {
      if (_typing_languages == null)
        return;
      remember_app_language();
      refresh_current_dictionary();
      refresh_candidates_view();
      refresh_predictions();
    }

    public void set_suggestions(Suggestions suggestions)
    {
      _candidates_view.set_candidates(suggestions);
    }

    public void personal_candidate_removed(String text)
    {
      _keyeventhandler.personal_candidate_removed(text);
    }

    public String provide_stateful_key_symbol(KeyValue.Stateful q)
    {
      switch (q)
      {
        case Complete_first: return completion_candidate(0);
        case Complete_second: return completion_candidate(1);
        case Complete_third: return completion_candidate(2);
        case Complete_emoji: return _suggestions.emoji_suggestion;
      }
      return "";
    }

    private String completion_candidate(int index)
    {
      return _suggestions.types[index] == Suggestions.CandidateType.COMPLETION
        ? _suggestions.suggestions[index] : null;
    }

    public void on_change_dictionary(String dict_name)
    {
      select_dictionary(dict_name);
    }

    public void launch_dictionaries_activity()
    {
      Keyboard2.this.launch_dictionaries_activity();
    }
  }

  private IBinder getConnectionToken()
  {
    return getWindow().getWindow().getAttributes().token;
  }

  private View inflate_view(int layout)
  {
    return View.inflate(new ContextThemeWrapper(this, _config.theme), layout, null);
  }
}
