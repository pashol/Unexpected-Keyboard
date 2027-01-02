package juloo.keyboard2;

import android.content.res.Resources;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.io.BufferedReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

public class Emoji
{
  private final KeyValue _kv;
  /** The same emoji without a skin tone. Is [this] for emojis that have no skin
      tone. */
  private Emoji _base = this;
  /** The same emoji with every skin tones, sorted. Empty for emojis that have a
      skin tone. */
  private final List<Emoji> _variants = new ArrayList<>();

  protected Emoji(String bytecode)
  {
    this._kv = new KeyValue(bytecode, KeyValue.Kind.String, 0, 0);
  }

  public KeyValue kv()
  {
    return _kv;
  }

  public Emoji base()
  {
    return _base;
  }

  public List<Emoji> variants()
  {
    return _variants;
  }

  @Override
  public String toString()
  {
    return _kv.getString();
  }

  private final static List<Emoji> _all = new ArrayList<>();
  private final static List<List<Emoji>> _groups = new ArrayList<>();
  private final static HashMap<String, Emoji> _stringMap = new HashMap<>();

  public static void init(Resources res)
  {
    if (!_all.isEmpty())
      return;

    try
    {
      InputStream inputStream = res.openRawResource(R.raw.emojis);
      load(new BufferedReader(new InputStreamReader(inputStream, "UTF-8")));
    }
    catch (IOException e) { Logs.exn("Emoji.init() failed", e); }
  }

  static void load(BufferedReader reader) throws IOException
  {
    String line;

    // Read emoji (until empty line)
    while (!(line = reader.readLine()).isEmpty())
    {
      Emoji e = new Emoji(line);
      _all.add(e);
      _stringMap.put(line, e);
    }
    link_variants();

    // Read group indices
    if ((line = reader.readLine()) != null)
    {
      String[] tokens = line.split(" ");
      for (int i = 0; i < tokens.length; i++)
      {
        int first = Integer.parseInt(tokens[i]);
        int end = (i + 1 < tokens.length) ?
          Integer.parseInt(tokens[i + 1]) : _all.size();
        _groups.add(base_emojis(_all.subList(first, end)));
      }
    }
  }

  /** Skin tone variants are not listed in the groups. */
  private static List<Emoji> base_emojis(List<Emoji> emojis)
  {
    List<Emoji> bases = new ArrayList<>();
    for (Emoji e : emojis)
      if (e._base == e)
        bases.add(e);
    return bases;
  }

  /** Emojis of several persons having different skin tones are encoded
      differently than the emoji without a skin tone. Keys are in the format
      returned by [remove_skin_tones]. */
  private static final String[][] MULTI_PERSON_BASES = {
    { "🫱‍🫲", "🤝" }, // Handshake
    { "🧑‍🐰‍🧑", "👯" }, // Bunny ears
    { "👨‍🐰‍👨", "👯‍♂" },
    { "👩‍🐰‍👩", "👯‍♀" },
    { "🧑‍🫯‍🧑", "🤼" }, // Wrestlers
    { "👨‍🫯‍👨", "🤼‍♂" },
    { "👩‍🫯‍👩", "🤼‍♀" },
    { "👩‍🤝‍👩", "👭" }, // Holding hands
    { "👩‍🤝‍👨", "👫" },
    { "👨‍🤝‍👨", "👬" },
    { "🧑‍❤‍💋‍🧑", "💏" }, // Kiss
    { "🧑‍❤‍🧑", "💑" }, // Couple with heart
  };

  /** Set [_base] and [_variants]. */
  private static void link_variants()
  {
    HashMap<String, Emoji> bases = new HashMap<>();
    for (Emoji e : _all)
      if (skin_tones(e.toString()).isEmpty())
        bases.put(remove_skin_tones(e.toString()), e);
    for (String[] m : MULTI_PERSON_BASES)
      if (bases.containsKey(m[1]))
        bases.put(m[0], bases.get(m[1]));
    for (Emoji e : _all)
    {
      if (skin_tones(e.toString()).isEmpty())
        continue;
      Emoji base = bases.get(remove_skin_tones(e.toString()));
      if (base == null)
        continue;
      e._base = base;
      base._variants.add(e);
    }
    for (Emoji e : _all)
      Collections.sort(e._variants, new Comparator<Emoji>()
          {
            @Override
            public int compare(Emoji a, Emoji b)
            {
              return skin_tones(a.toString()).compareTo(skin_tones(b.toString()));
            }
          });
  }

  private static boolean is_skin_tone(int codepoint)
  {
    return codepoint >= 0x1F3FB && codepoint <= 0x1F3FF;
  }

  /** The skin tone of each persons. A single skin tone applies to everyone. */
  private static String skin_tones(String s)
  {
    StringBuilder tones = new StringBuilder();
    for (int i = 0; i < s.length(); i = s.offsetByCodePoints(i, 1))
      if (is_skin_tone(s.codePointAt(i)))
        tones.appendCodePoint(s.codePointAt(i));
    if (tones.length() == 2)
      tones.append(tones.toString());
    return tones.toString();
  }

  /** Also remove the variation selectors, which are not present next to a skin
      tone. */
  private static String remove_skin_tones(String s)
  {
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < s.length(); i = s.offsetByCodePoints(i, 1))
    {
      int c = s.codePointAt(i);
      if (!is_skin_tone(c) && c != 0xFE0F)
        out.appendCodePoint(c);
    }
    return out.toString();
  }

  public static int getNumGroups()
  {
    return _groups.size();
  }

  public static List<Emoji> getEmojisByGroup(int groupIndex)
  {
    return _groups.get(groupIndex);
  }

  public static Emoji getEmojiByString(String value)
  {
    return _stringMap.get(value);
  }
}
