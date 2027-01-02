package juloo.keyboard2.prediction;

import android.content.Context;
import android.content.res.AssetManager;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A ready prediction pack selected from the APK's reviewed language-pack
    registry. The dictionary itself isn't in the APK, it is downloaded. */
public final class ProductionPredictionPack
{
  private final String _dictionary_asset;
  private final String _manifest_asset;
  private final String _locale;
  private final String _sha256;
  /** Path of the compressed dictionary in the repository. */
  private final String _download;
  private final int _download_size;

  private ProductionPredictionPack(String dictionary_asset, String manifest_asset, String locale,
      String sha256, String download, int download_size)
  {
    _dictionary_asset = dictionary_asset;
    _manifest_asset = manifest_asset;
    _locale = locale;
    _sha256 = sha256;
    _download = download;
    _download_size = download_size;
  }

  public String dictionary_asset() { return _dictionary_asset; }
  /** Relative to the directory of the registry. */
  public String download() { return _download; }
  /** In bytes. */
  public int download_size() { return _download_size; }

  /** Where the packs are installed. */
  public static File directory(Context context)
  {
    return new File(context.getFilesDir(), "prediction");
  }

  public static ProductionPredictionPack load(AssetManager assets, String language_tag) throws IOException
  {
    ProductionPredictionPack selected = select(read(assets.open("latinime/packs/language_packs.json")), language_tag);
    if (selected == null)
      return null;
    return with_manifest(selected, read(assets.open("latinime/packs/" + selected._manifest_asset)));
  }

  static ProductionPredictionPack with_manifest(ProductionPredictionPack selected, String json) throws IOException
  {
    JSONObject manifest = object(json);
    require_keys(manifest, new String[] {
        "combined_source_sha256", "compiler", "format_version", "locale", "output_sha256", "sources", "timestamp",
    });
    if (!(manifest.opt("compiler") instanceof JSONObject) || !(manifest.opt("sources") instanceof JSONObject)
        || manifest.optInt("format_version", -1) != 202 || !selected._locale.equals(string(manifest, "locale")))
      throw new IOException("Prediction pack manifest has an invalid schema");
    String sha256 = string(manifest, "output_sha256");
    if (!sha256.matches("[0-9a-f]{64}"))
      throw new IOException("Prediction pack manifest has no valid output hash");
    return new ProductionPredictionPack(selected._dictionary_asset, selected._manifest_asset,
        selected._locale, sha256, selected._download, selected._download_size);
  }

  static ProductionPredictionPack select(String registry, String language_tag) throws IOException
  {
    if (language_tag == null)
      return null;
    JSONObject root = object(registry);
    require_keys(root, new String[] { "format_version", "packs" });
    if (root.optInt("format_version", -1) != 202 || !(root.opt("packs") instanceof JSONArray))
      throw new IOException("Prediction pack registry has an invalid schema");
    Locale requested = Locale.forLanguageTag(language_tag);
    String requested_tag = requested.toLanguageTag();
    ArrayList<ProductionPredictionPack> packs = new ArrayList<ProductionPredictionPack>();
    JSONArray entries = root.optJSONArray("packs");
    for (int index = 0; index < entries.length(); ++index)
    {
      if (!(entries.opt(index) instanceof JSONObject))
        throw new IOException("Prediction pack registry entries must be objects");
      JSONObject entry = entries.optJSONObject(index);
      if (!"ready".equals(entry.opt("state")))
        continue;
      String dictionary = asset_name(entry, "dictionary");
      String manifest = asset_name(entry, "manifest");
      String locale = string(entry, "locale");
      if (!"ready".equals(string(entry, "state")))
        throw new IOException("Prediction pack registry has an invalid ready entry");
      ProductionPredictionPack pack = new ProductionPredictionPack(dictionary, manifest, locale, null,
          download_path(entry), entry.optInt("download_size", 0));
      if (Locale.forLanguageTag(locale).toLanguageTag().equals(requested_tag))
        return pack;
      packs.add(pack);
    }
    for (ProductionPredictionPack pack : packs)
      if (Locale.forLanguageTag(pack._locale).getLanguage().equals(requested.getLanguage()))
        return pack;
    return null;
  }

  static boolean matches_sha256(File file, String expected) throws IOException
  {
    return matches_sha256(new FileInputStream(file), expected);
  }

  /** The dictionary to use or [null]. An older version is used until the
      current one is downloaded. */
  public File find_installed(File directory)
  {
    File current = installed_file(directory, _dictionary_asset, _sha256);
    if (current.isFile())
      return current;
    for (File f : versions(directory, _dictionary_asset))
      return f;
    return null;
  }

  public boolean is_up_to_date(File directory)
  {
    return installed_file(directory, _dictionary_asset, _sha256).isFile();
  }

  /** Install the dictionary read from [input]. Must not be called from the main
      thread. */
  public void install(InputStream input, File directory) throws IOException
  {
    File destination = installed_file(directory, _dictionary_asset, _sha256);
    install(input, destination, _sha256);
    remove_old_versions(directory, _dictionary_asset, destination);
  }

  public void uninstall(File directory)
  {
    remove_old_versions(directory, _dictionary_asset, null);
  }

  /** The name contains the hash, an existing file is complete and up to date. */
  static File installed_file(File directory, String asset, String sha256)
  {
    return new File(directory, sha256 + "-" + asset);
  }

  /** Copy [input] to [destination] atomically and only if the hash matches. */
  static void install(InputStream input, File destination, String sha256) throws IOException
  {
    File directory = destination.getParentFile();
    File temporary = new File(directory, destination.getName() + ".tmp");
    try
    {
      try
      {
        if (!directory.isDirectory() && !directory.mkdirs())
          throw new IOException("Unable to create prediction directory");
        try (FileOutputStream output = new FileOutputStream(temporary))
        {
          byte[] buffer = new byte[65536];
          for (int count; (count = input.read(buffer)) != -1;)
            output.write(buffer, 0, count);
          output.getFD().sync();
        }
      }
      finally { input.close(); }
      if (!matches_sha256(temporary, sha256))
        throw new IOException("Prediction dictionary hash does not match its manifest");
      if (!temporary.renameTo(destination))
        throw new IOException("Unable to install prediction dictionary");
    }
    finally { temporary.delete(); }
  }

  /** Remove the files installed by older versions of the app. Remove every
      version if [current] is [null]. */
  static void remove_old_versions(File directory, String asset, File current)
  {
    for (File f : versions(directory, asset))
      if (!f.equals(current))
        f.delete();
    new File(directory, asset).delete(); // Name used by the first versions
  }

  /** The installed files for [asset], which were verified when installed. */
  private static List<File> versions(File directory, String asset)
  {
    List<File> results = new ArrayList<File>();
    File[] files = directory.listFiles();
    if (files != null)
      for (File f : files)
        if (f.getName().matches("[0-9a-f]{64}-" + Pattern.quote(asset)))
          results.add(f);
    return results;
  }

  private static JSONObject object(String json) throws IOException
  {
    try { return new JSONObject(json); }
    catch (JSONException error) { throw new IOException("Prediction pack JSON is invalid", error); }
  }

  private static String string(JSONObject object, String name) throws IOException
  {
    Object value = object.opt(name);
    if (!(value instanceof String) || ((String)value).isEmpty())
      throw new IOException("Prediction pack JSON field " + name + " must be a nonempty string");
    return (String)value;
  }

  private static String asset_name(JSONObject object, String name) throws IOException
  {
    String value = string(object, name);
    if (value.indexOf('/') >= 0 || value.indexOf('\\') >= 0 || ".".equals(value) || "..".equals(value))
      throw new IOException("Prediction pack asset name must be a basename");
    return value;
  }

  private static String download_path(JSONObject entry) throws IOException
  {
    String path = string(entry, "download");
    if (!path.matches("download/[0-9a-f]{16}-[A-Za-z-]+\\.dict\\.gz"))
      throw new IOException("Prediction pack download path is invalid");
    return path;
  }

  private static void require_keys(JSONObject object, String[] expected) throws IOException
  {
    if (object.length() != expected.length)
      throw new IOException("Prediction pack JSON has unexpected fields");
    for (String name : expected)
      if (!object.has(name))
        throw new IOException("Prediction pack JSON is missing " + name);
  }

  private static boolean matches_sha256(InputStream input, String expected) throws IOException
  {
    try
    {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      try
      {
        byte[] buffer = new byte[8192];
        for (int count; (count = input.read(buffer)) != -1;)
          digest.update(buffer, 0, count);
      }
      finally { input.close(); }
      StringBuilder actual = new StringBuilder();
      for (byte value : digest.digest())
        actual.append(String.format("%02x", value & 0xff));
      return actual.toString().equals(expected);
    }
    catch (NoSuchAlgorithmException e) { throw new IOException("SHA-256 is unavailable", e); }
  }

  private static String read(InputStream input) throws IOException
  {
    StringBuilder result = new StringBuilder();
    try
    {
      byte[] buffer = new byte[8192];
      for (int count; (count = input.read(buffer)) != -1;)
        result.append(new String(buffer, 0, count, "UTF-8"));
      return result.toString();
    }
    finally { input.close(); }
  }
}
