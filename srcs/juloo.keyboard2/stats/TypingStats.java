package juloo.keyboard2.stats;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build.VERSION;
import android.os.UserManager;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Collects how accurately the user types. Nothing is corrected using this
    data, it is only meant to be analyzed.

    Only sums are stored: no text, no words, no digits and no order in which
    characters were typed. The few last characters are kept in memory to
    recognize corrections.

    The sums are separated by version of the app to be able to compare them. */
public final class TypingStats
{
  public static final String CHARACTERS = "characters";
  public static final String BACKSPACES = "backspaces";
  public static final String DELETED_WORDS = "deleted_words";
  public static final String SUGGESTIONS_PICKED = "suggestions_picked";
  public static final String AUTOCORRECTIONS = "autocorrections";
  public static final String AUTOCORRECTIONS_UNDONE = "autocorrections_undone";

  /** Longer deletions are considered to be rewording rather than a correction
      of a typing mistake. */
  static final int MAX_CORRECTION_LENGTH = 4;
  static final int HISTORY_LENGTH = 16;
  /** Cells of the tap grid per key width and per row height. */
  static final int GRID_RESOLUTION = 10;
  /** The period with the fewest characters is forgotten when there are more. */
  static final int MAX_PERIODS = 5;
  /** Version [1] had a single period and no position in [Substitution]. */
  private static final int FORMAT_VERSION = 2;

  /** A key press. Lengths are expressed in the width of a key of size 1 and in
      the height of a row. */
  public static final class Touch
  {
    /** Layout and orientation. */
    public final String layout;
    /** Label of the center symbol of the pressed key. */
    public final String key;
    /** Position of the press relative to the center of the key. */
    public final float dx, dy;
    /** Position of the center and size of the key. */
    public final float cx, cy, width, height;
    public final boolean swipe;

    public Touch(String layout_, String key_, float dx_, float dy_, float cx_,
        float cy_, float width_, float height_, boolean swipe_)
    {
      layout = layout_;
      key = key_;
      dx = dx_;
      dy = dy_;
      cx = cx_;
      cy = cy_;
      width = width_;
      height = height_;
      swipe = swipe_;
    }
  }

  /** Sums of the offsets of the taps on a key. */
  public static final class Key
  {
    public int n;
    public double dx, dy, dx2, dy2, dxdy;
    public double cx, cy, width, height;
    /** Number of taps in each cell of a grid, indexed by ["x,y"]. The cell
        [0,0] is centered on the key. */
    final Map<String, Integer> grid = new TreeMap<String, Integer>();
  }

  /** A character that was deleted and replaced by an other one. */
  public static final class Substitution
  {
    public int n;
    /** How many times the wrong character was typed with a swipe. */
    public int swipes;
    /** Where the key of the wrong character was tapped, like [Key.grid]. Swipes
        are not included. */
    final Map<String, Integer> grid = new TreeMap<String, Integer>();
  }

  private static final class Typed
  {
    /** [null] for a space that was added automatically. */
    final String out;
    final String layout;
    final boolean swipe;
    /** Position of the tap in the grid. */
    final String cell;

    Typed(String out_, String layout_, boolean swipe_, String cell_)
    {
      out = out_;
      layout = layout_;
      swipe = swipe_;
      cell = cell_;
    }
  }

  /** What was collected with the same version of the app. */
  private static final class Period
  {
    /** When the app was installed or updated, [0] if unknown. */
    final long app_updated;
    final int grid_resolution;
    /** Indexed by layout then key. */
    final Map<String, Map<String, Key>> keys =
      new TreeMap<String, Map<String, Key>>();
    /** Indexed by layout then ["key>output"]. */
    final Map<String, Map<String, Integer>> swipes =
      new TreeMap<String, Map<String, Integer>>();
    /** Indexed by layout then output. */
    final Map<String, Map<String, Integer>> typed =
      new TreeMap<String, Map<String, Integer>>();
    final Map<String, Map<String, Integer>> deleted =
      new TreeMap<String, Map<String, Integer>>();
    /** Indexed by layout then ["wrong>right"]. */
    final Map<String, Map<String, Substitution>> substitutions =
      new TreeMap<String, Map<String, Substitution>>();
    final Map<String, Integer> totals = new TreeMap<String, Integer>();

    Period(long app_updated_, int grid_resolution_)
    {
      app_updated = app_updated_;
      grid_resolution = grid_resolution_;
    }
  }

  private static TypingStats _instance = null;

  private final File _file;
  private final long _app_updated;
  /** The oldest first. */
  private final List<Period> _periods = new ArrayList<Period>();
  /** The last of [_periods]. */
  private Period _current;
  private boolean _dirty = false;

  /** The last characters that were typed, the most recent last. */
  private final List<Typed> _history = new ArrayList<Typed>();
  /** Characters removed with backspace, the first one in the text last. */
  private final List<Typed> _removed = new ArrayList<Typed>();

  /** [null] until [load()] succeeded. */
  public static synchronized TypingStats instance() { return _instance; }

  /** Slow, must not be called from the main thread. Returns [null] while the
      device is locked after a reboot or if the file can't be read. */
  public static synchronized TypingStats load(Context context)
  {
    if (_instance == null && is_storage_unlocked(context))
    {
      try
      {
        _instance = new TypingStats(
            new File(context.getNoBackupFilesDir(), "typing_statistics.json"),
            app_updated(context));
      }
      catch (IOException e) {} // Don't overwrite the file, try again later.
    }
    return _instance;
  }

  private static boolean is_storage_unlocked(Context context)
  {
    if (VERSION.SDK_INT < 24)
      return true;
    UserManager users = (UserManager)context.getSystemService(Context.USER_SERVICE);
    return users == null || users.isUserUnlocked();
  }

  /** The version number is not enough, it's the same for development builds. */
  private static long app_updated(Context context)
  {
    try
    {
      return context.getPackageManager()
        .getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
    }
    catch (PackageManager.NameNotFoundException e) { return 0; }
  }

  /** Only for tests. */
  public static synchronized void set_instance(TypingStats s) { _instance = s; }

  public TypingStats(File file) throws IOException { this(file, 0); }

  /** A new period is started if [app_updated] changed. */
  public TypingStats(File file, long app_updated) throws IOException
  {
    _file = file;
    _app_updated = app_updated;
    if (file.exists())
      read();
    start_period();
  }

  /** Continue the last period if it was collected in the same conditions. */
  private void start_period()
  {
    int last = _periods.size() - 1;
    if (last >= 0 && _periods.get(last).app_updated == _app_updated
        && _periods.get(last).grid_resolution == GRID_RESOLUTION)
    {
      _current = _periods.get(last);
      return;
    }
    for (int i = last; i >= 0; i--)
      if (characters(_periods.get(i)) == 0)
        _periods.remove(i);
    while (_periods.size() >= MAX_PERIODS)
    {
      int smallest = 0;
      for (int i = 1; i < _periods.size(); i++)
        if (characters(_periods.get(i)) < characters(_periods.get(smallest)))
          smallest = i;
      _periods.remove(smallest);
    }
    _current = new Period(_app_updated, GRID_RESOLUTION);
    _periods.add(_current);
  }

  private static int characters(Period p) { return get(p.totals, CHARACTERS); }

  private void read() throws IOException
  {
    try (InputStream stream = new FileInputStream(_file))
    {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buffer = new byte[4096];
      int n;
      while ((n = stream.read(buffer)) > 0)
        bytes.write(buffer, 0, n);
      parse(new JSONObject(bytes.toString("UTF-8")));
    }
    catch (JSONException e) { throw new IOException(e); }
  }

  /** A key was pressed, whatever it does. */
  public synchronized void tap(Touch t)
  {
    if (t.swipe)
      return;
    Key k = section(_current.keys, t.layout).get(t.key);
    if (k == null)
    {
      k = new Key();
      section(_current.keys, t.layout).put(t.key, k);
    }
    k.n++;
    k.dx += t.dx;
    k.dy += t.dy;
    k.dx2 += t.dx * t.dx;
    k.dy2 += t.dy * t.dy;
    k.dxdy += t.dx * t.dy;
    k.cx = t.cx;
    k.cy = t.cy;
    k.width = t.width;
    k.height = t.height;
    increment(k.grid, cell(t));
  }

  private static String cell(Touch t)
  {
    return cell(t.dx) + "," + cell(t.dy);
  }

  private static int cell(float offset)
  {
    return Math.round(offset * GRID_RESOLUTION);
  }

  /** A character was entered in the editor by pressing a key. */
  public synchronized void typed(String out, Touch t)
  {
    increment(_current.totals, CHARACTERS);
    increment(section(_current.typed, t.layout), out);
    if (t.swipe)
      increment(section(_current.swipes, t.layout), t.key + ">" + out);
    detect_substitution(out, t);
    remember(new Typed(out, t.layout, t.swipe, cell(t)));
  }

  /** A space was added after the last character without the user typing it. */
  public synchronized void auto_space()
  {
    remember(new Typed(null, null, false, null));
  }

  /** The automatically added space was removed again. */
  public synchronized void remove_auto_space()
  {
    int last = _history.size() - 1;
    if (last >= 0 && _history.get(last).out == null)
      _history.remove(last);
  }

  /** One character was removed before the cursor. */
  public synchronized void backspace()
  {
    increment(_current.totals, BACKSPACES);
    if (_history.isEmpty())
    {
      _removed.clear();
      return;
    }
    Typed last = _history.remove(_history.size() - 1);
    _removed.add(last);
    if (last.out != null)
      increment(section(_current.deleted, last.layout), last.out);
  }

  /** The text before the cursor is not what was last typed anymore. */
  public synchronized void forget_context()
  {
    _history.clear();
    _removed.clear();
  }

  public synchronized void count(String name)
  {
    increment(_current.totals, name);
  }

  /** Compare the character that is typed to the one that was removed at the
      same position. */
  private void detect_substitution(String out, Touch t)
  {
    while (!_removed.isEmpty() && _removed.get(_removed.size() - 1).out == null)
      _removed.remove(_removed.size() - 1);
    int size = _removed.size();
    if (size == 0)
      return;
    if (size > MAX_CORRECTION_LENGTH)
    {
      _removed.clear();
      return;
    }
    Typed wrong = _removed.remove(size - 1);
    if (wrong.out.equals(out))
      return; // Retyped as before, look at the next character.
    // A missing, duplicated or swapped character shifts the following ones,
    // it is not a substitution.
    boolean shifted = size > 1 && out.equals(_removed.get(size - 2).out);
    _removed.clear();
    if (shifted)
      return;
    Map<String, Substitution> section = section(_current.substitutions, wrong.layout);
    String pair = wrong.out + ">" + out;
    Substitution s = section.get(pair);
    if (s == null)
    {
      s = new Substitution();
      section.put(pair, s);
    }
    s.n++;
    if (wrong.swipe)
      s.swipes++;
    else
      increment(s.grid, wrong.cell);
  }

  private void remember(Typed t)
  {
    _history.add(t);
    if (_history.size() > HISTORY_LENGTH)
      _history.remove(0);
    _dirty = true;
  }

  private static <T> Map<String, T> section(Map<String, Map<String, T>> map,
      String layout)
  {
    Map<String, T> s = map.get(layout);
    if (s == null)
    {
      s = new TreeMap<String, T>();
      map.put(layout, s);
    }
    return s;
  }

  private void increment(Map<String, Integer> map, String key)
  {
    map.put(key, get(map, key) + 1);
    _dirty = true;
  }

  private static int get(Map<String, Integer> map, String key)
  {
    Integer v = map.get(key);
    return (v == null) ? 0 : v;
  }

  /* Reading the statistics. Of the current period unless specified. */

  /** Of all periods. */
  public synchronized int total(String name)
  {
    int sum = 0;
    for (Period p : _periods)
      sum += get(p.totals, name);
    return sum;
  }

  public synchronized Key key(String layout, String key)
  {
    Map<String, Key> s = _current.keys.get(layout);
    return (s == null) ? null : s.get(key);
  }

  public synchronized int grid_count(String layout, String key, int x, int y)
  {
    Key k = key(layout, key);
    return (k == null) ? 0 : get(k.grid, x + "," + y);
  }

  public synchronized int typed_count(String layout, String out)
  {
    Map<String, Integer> s = _current.typed.get(layout);
    return (s == null) ? 0 : get(s, out);
  }

  public synchronized int deleted_count(String layout, String out)
  {
    Map<String, Integer> s = _current.deleted.get(layout);
    return (s == null) ? 0 : get(s, out);
  }

  public synchronized Substitution substitution(String layout, String wrong,
      String right)
  {
    Map<String, Substitution> s = _current.substitutions.get(layout);
    return (s == null) ? null : s.get(wrong + ">" + right);
  }

  /** How many of the wrong taps of a substitution are in a cell of the grid. */
  public synchronized int substitution_grid_count(String layout, String wrong,
      String right, int x, int y)
  {
    Substitution s = substitution(layout, wrong, right);
    return (s == null) ? 0 : get(s.grid, x + "," + y);
  }

  synchronized int periods_count() { return _periods.size(); }

  /** The most frequent substitutions of all periods and layouts, like ["n>m: 12"]. */
  public synchronized List<String> top_substitutions(int limit)
  {
    final Map<String, Integer> sums = new TreeMap<String, Integer>();
    for (Period p : _periods)
      for (Map<String, Substitution> layout : p.substitutions.values())
        for (Map.Entry<String, Substitution> e : layout.entrySet())
          sums.put(e.getKey(), get(sums, e.getKey()) + e.getValue().n);
    List<String> pairs = new ArrayList<String>(sums.keySet());
    Collections.sort(pairs, new Comparator<String>()
        {
          public int compare(String a, String b) { return sums.get(b) - sums.get(a); }
        });
    List<String> results = new ArrayList<String>();
    for (String p : pairs.subList(0, Math.min(limit, pairs.size())))
      results.add(p.replace(">", " \u2192 ") + ": " + sums.get(p));
    return results;
  }

  /* Persistence */

  public synchronized String to_json()
  {
    try
    {
      JSONArray periods = new JSONArray();
      for (Period p : _periods)
        periods.put(period_to_json(p));
      return new JSONObject()
        .put("version", FORMAT_VERSION)
        .put("periods", periods)
        .toString(1);
    }
    catch (JSONException e) { throw new IllegalStateException(e); }
  }

  private static JSONObject period_to_json(Period p) throws JSONException
  {
    JSONObject keys = new JSONObject();
    for (Map.Entry<String, Map<String, Key>> layout : p.keys.entrySet())
    {
      JSONObject o = new JSONObject();
      for (Map.Entry<String, Key> e : layout.getValue().entrySet())
      {
        Key k = e.getValue();
        o.put(e.getKey(), new JSONObject()
            .put("n", k.n)
            .put("dx", k.dx).put("dy", k.dy)
            .put("dx2", k.dx2).put("dy2", k.dy2).put("dxdy", k.dxdy)
            .put("cx", k.cx).put("cy", k.cy)
            .put("width", k.width).put("height", k.height)
            .put("grid", counts_to_json(k.grid)));
      }
      keys.put(layout.getKey(), o);
    }
    JSONObject substitutions = new JSONObject();
    for (Map.Entry<String, Map<String, Substitution>> layout : p.substitutions.entrySet())
    {
      JSONObject o = new JSONObject();
      for (Map.Entry<String, Substitution> e : layout.getValue().entrySet())
        o.put(e.getKey(), new JSONArray()
            .put(e.getValue().n).put(e.getValue().swipes)
            .put(counts_to_json(e.getValue().grid)));
      substitutions.put(layout.getKey(), o);
    }
    return new JSONObject()
      .put("app_updated", p.app_updated)
      .put("grid_resolution", p.grid_resolution)
      .put("totals", counts_to_json(p.totals))
      .put("keys", keys)
      .put("typed", sections_to_json(p.typed))
      .put("deleted", sections_to_json(p.deleted))
      .put("swipes", sections_to_json(p.swipes))
      .put("substitutions", substitutions);
  }

  private static JSONObject counts_to_json(Map<String, Integer> counts)
    throws JSONException
  {
    JSONObject o = new JSONObject();
    for (Map.Entry<String, Integer> e : counts.entrySet())
      o.put(e.getKey(), e.getValue().intValue());
    return o;
  }

  private static JSONObject sections_to_json(
      Map<String, Map<String, Integer>> sections) throws JSONException
  {
    JSONObject o = new JSONObject();
    for (Map.Entry<String, Map<String, Integer>> e : sections.entrySet())
      o.put(e.getKey(), counts_to_json(e.getValue()));
    return o;
  }

  private void parse(JSONObject json) throws JSONException
  {
    int version = json.getInt("version");
    if (version == 1)
    {
      _periods.add(parse_period(json));
      return;
    }
    if (version != FORMAT_VERSION)
      throw new JSONException("Unknown version");
    JSONArray periods = json.getJSONArray("periods");
    for (int i = 0; i < periods.length(); i++)
      _periods.add(parse_period(periods.getJSONObject(i)));
  }

  private static Period parse_period(JSONObject json) throws JSONException
  {
    Period p = new Period(json.optLong("app_updated", 0),
        json.getInt("grid_resolution"));
    parse_counts(json.getJSONObject("totals"), p.totals);
    parse_sections(json.getJSONObject("typed"), p.typed);
    parse_sections(json.getJSONObject("deleted"), p.deleted);
    parse_sections(json.getJSONObject("swipes"), p.swipes);
    JSONObject keys = json.getJSONObject("keys");
    for (Iterator<String> layouts = keys.keys(); layouts.hasNext();)
    {
      String layout = layouts.next();
      JSONObject o = keys.getJSONObject(layout);
      for (Iterator<String> it = o.keys(); it.hasNext();)
      {
        String name = it.next();
        JSONObject v = o.getJSONObject(name);
        Key k = new Key();
        k.n = v.getInt("n");
        k.dx = v.getDouble("dx");
        k.dy = v.getDouble("dy");
        k.dx2 = v.getDouble("dx2");
        k.dy2 = v.getDouble("dy2");
        k.dxdy = v.getDouble("dxdy");
        k.cx = v.getDouble("cx");
        k.cy = v.getDouble("cy");
        k.width = v.getDouble("width");
        k.height = v.getDouble("height");
        JSONObject grid = v.optJSONObject("grid");
        if (grid != null)
          parse_counts(grid, k.grid);
        section(p.keys, layout).put(name, k);
      }
    }
    JSONObject substitutions = json.getJSONObject("substitutions");
    for (Iterator<String> layouts = substitutions.keys(); layouts.hasNext();)
    {
      String layout = layouts.next();
      JSONObject o = substitutions.getJSONObject(layout);
      for (Iterator<String> it = o.keys(); it.hasNext();)
      {
        String pair = it.next();
        Substitution s = new Substitution();
        s.n = o.getJSONArray(pair).getInt(0);
        s.swipes = o.getJSONArray(pair).getInt(1);
        JSONObject grid = o.getJSONArray(pair).optJSONObject(2);
        if (grid != null)
          parse_counts(grid, s.grid);
        section(p.substitutions, layout).put(pair, s);
      }
    }
    return p;
  }

  private static void parse_counts(JSONObject o, Map<String, Integer> dst)
    throws JSONException
  {
    for (Iterator<String> it = o.keys(); it.hasNext();)
    {
      String key = it.next();
      dst.put(key, o.getInt(key));
    }
  }

  private static void parse_sections(JSONObject o,
      Map<String, Map<String, Integer>> dst) throws JSONException
  {
    for (Iterator<String> it = o.keys(); it.hasNext();)
    {
      String layout = it.next();
      parse_counts(o.getJSONObject(layout), section(dst, layout));
    }
  }

  /** Write the changes to the file. Can be called from any thread. */
  public void flush()
  {
    synchronized (_file)
    {
      String json;
      synchronized (this)
      {
        if (!_dirty)
          return;
        json = to_json();
        _dirty = false;
      }
      File temporary = new File(_file.getPath() + ".tmp");
      boolean written = false;
      try
      {
        try (FileOutputStream stream = new FileOutputStream(temporary))
        {
          write(stream, json);
          stream.getFD().sync();
        }
        written = temporary.renameTo(_file);
      }
      catch (IOException e) {}
      finally { temporary.delete(); }
      if (!written)
        synchronized (this) { _dirty = true; }
    }
  }

  public static void write(OutputStream stream, String json) throws IOException
  {
    stream.write(json.getBytes("UTF-8"));
    stream.flush();
  }

  /** Delete everything that was collected. */
  public void clear()
  {
    synchronized (_file)
    {
      synchronized (this)
      {
        _periods.clear();
        start_period();
        forget_context();
        _dirty = false;
      }
      _file.delete();
    }
  }
}
