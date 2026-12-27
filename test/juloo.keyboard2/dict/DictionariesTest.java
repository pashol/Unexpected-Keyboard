package juloo.keyboard2.dict;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class DictionariesTest
{
  static Set<String> set(String... names)
  {
    return new HashSet<String>(Arrays.asList(names));
  }

  @Test
  public void switches_between_two_dictionaries()
  {
    Set<String> installed = set("de_CH", "en_US");
    assertEquals("en_US", Dictionaries.other_dictionary(installed, "de_CH"));
    assertEquals("de_CH", Dictionaries.other_dictionary(installed, "en_US"));
  }

  @Test
  public void requires_a_choice_without_exactly_one_alternative()
  {
    assertNull(Dictionaries.other_dictionary(set(), null));
    assertNull(Dictionaries.other_dictionary(set("de_CH"), "de_CH"));
    assertNull(Dictionaries.other_dictionary(set("de_CH", "en_US"), null));
    assertNull(Dictionaries.other_dictionary(set("de_CH", "en_US"), "fr"));
    assertNull(Dictionaries.other_dictionary(set("de_CH", "en_US", "fr"), "fr"));
  }

  @Test
  public void short_label_is_the_language()
  {
    Set<String> installed = set("de_CH", "en_US", "ceb");
    assertEquals("DE", Dictionaries.short_label(installed, "de_CH"));
    assertEquals("EN", Dictionaries.short_label(installed, "en_US"));
    assertEquals("CEB", Dictionaries.short_label(installed, "ceb"));
  }

  @Test
  public void short_label_includes_the_region_when_ambiguous()
  {
    Set<String> installed = set("de", "de_CH", "en_US");
    assertEquals("DE-CH", Dictionaries.short_label(installed, "de_CH"));
    assertEquals("DE", Dictionaries.short_label(installed, "de"));
    assertEquals("EN", Dictionaries.short_label(installed, "en_US"));
  }

  @Test
  public void language_tag_matches_the_prediction_packs()
  {
    assertEquals("de-CH", Dictionaries.language_tag("de_CH"));
    assertEquals("en-US", Dictionaries.language_tag("en_US"));
  }

  @Test
  public void selection_depends_only_on_the_layout()
  {
    assertEquals("selection:layout-0", Dictionaries.dict_selection_pref_name(0));
    assertNotEquals(Dictionaries.dict_selection_pref_name(0),
        Dictionaries.dict_selection_pref_name(1));
  }
}
