package juloo.keyboard2.dict;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import juloo.keyboard2.Logs;
import juloo.keyboard2.prediction.ProductionPredictionPack;

/** The next-word predictions that are installed along with the dictionaries.
    Several dictionaries can use the same pack, for example ["en_US"] and
    ["en_GB"]. */
final class PredictionPacks
{
  enum Status { UNSUPPORTED, MISSING, OUTDATED, INSTALLED }

  final Context _context;
  final File _directory;
  final Map<String, ProductionPredictionPack> _packs =
    new HashMap<String, ProductionPredictionPack>();

  PredictionPacks(Context context)
  {
    _context = context;
    _directory = ProductionPredictionPack.directory(context);
  }

  Status status(String dict_name)
  {
    ProductionPredictionPack pack = find(dict_name);
    return (pack == null) ? Status.UNSUPPORTED :
      pack.is_up_to_date(_directory) ? Status.INSTALLED :
      (pack.find_installed(_directory) == null) ? Status.MISSING :
      Status.OUTDATED;
  }

  /** What is left to download for the given dictionary, in bytes. */
  int missing_size(String dict_name)
  {
    Status s = status(dict_name);
    return (s == Status.MISSING || s == Status.OUTDATED) ?
      find(dict_name).download_size() : 0;
  }

  /** Path of the pack in the repository. */
  String download_path(String dict_name) { return find(dict_name).download(); }

  /** [input] is the decompressed pack. */
  void install(String dict_name, InputStream input) throws IOException
  {
    find(dict_name).install(input, _directory);
  }

  /** Remove the pack of [dict_name] unless it's used by one of the
      dictionaries still [installed]. */
  void uninstall(String dict_name, Set<String> installed)
  {
    ProductionPredictionPack pack = find(dict_name);
    if (pack == null)
      return;
    for (String other : installed)
    {
      ProductionPredictionPack p = find(other);
      if (p != null && p.dictionary_asset().equals(pack.dictionary_asset()))
        return;
    }
    pack.uninstall(_directory);
  }

  /** Return [null] if there are no predictions for this language. */
  private synchronized ProductionPredictionPack find(String dict_name)
  {
    if (!_packs.containsKey(dict_name))
    {
      ProductionPredictionPack pack = null;
      try
      {
        pack = ProductionPredictionPack.load(_context.getAssets(),
            Dictionaries.language_tag(dict_name));
      }
      catch (IOException e) { Logs.exn(dict_name, e); }
      _packs.put(dict_name, pack);
    }
    return _packs.get(dict_name);
  }
}
