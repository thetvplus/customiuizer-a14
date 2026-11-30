"""Behavior-parity contracts for generated lazy preference resources and search data."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
from tools.settings_schema import read_element, preference_sources
from tools import generate_preference_artifacts as production_generator
from pathlib import Path


class ComposeStringArgumentsTest(unittest.TestCase):
    def test_canonical_json_and_legacy_analyzer_paths_generate_identical_artifacts(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name, source in (("canonical", REPO_ROOT / "app/settings"), ("alias", SOURCE_DIR)):
                production_generator.generate(source, root / name / "res", root / name / "kotlin")
            files = lambda path: {str(p.relative_to(path)): p.read_bytes() for p in path.rglob("*") if p.is_file()}
            self.assertEqual(files(root / "canonical"), files(root / "alias"))

    def test_generation_reads_each_definition_once_and_preserves_input_trees(self):
        original = production_generator.read_element
        loaded = []

        def read(path):
            root = original(path)
            loaded.append((path, root, _signature(root)))
            return root

        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch.object(production_generator, "read_element", side_effect=read):
                production_generator.generate(SOURCE_DIR, root / "res", root / "kotlin")
            self.assertEqual(set(preference_sources(SOURCE_DIR)), {path for path, _, _ in loaded})
            self.assertEqual(len(preference_sources(SOURCE_DIR)), len(loaded))
            for _, element, before in loaded:
                self.assertEqual(before, _signature(element))

    def test_slider_strings_are_typed_without_redundant_literal_conversion(self):
        from tools.compose_preferences import _page_body
        root = ET.fromstring('''<PreferenceScreen xmlns:android="http://schemas.android.com/apk/res/android"
            xmlns:app="http://schemas.android.com/apk/res-auto"><SeekBarPreference android:key="test"
            app:format="%d" app:offtext="@string/app_name" app:note="@android:string/ok" /></PreferenceScreen>''')
        output = "\n".join(_page_body(root))
        self.assertIn('"%d"', output)
        self.assertIn('context.getString(R.string.app_name)', output)
        self.assertIn('context.getString(android.R.string.ok)', output)
        self.assertNotIn('.toString()', output)


REPO_ROOT = Path(__file__).resolve().parent.parent.parent
SOURCE_DIR = REPO_ROOT / "app" / "src" / "main" / "res" / "xml"
GENERATOR = REPO_ROOT / "tools" / "generate_preference_artifacts.py"
ANDROID_NS = "http://schemas.android.com/apk/res/android"
AUTO_NS = "http://schemas.android.com/apk/res-auto"
ANDROID_KEY = f"{{{ANDROID_NS}}}key"
ANDROID_TITLE = f"{{{ANDROID_NS}}}title"
ANDROID_DEPENDENCY = f"{{{ANDROID_NS}}}dependency"
PREFERENCE_CATEGORY = "tv.withaibuild.customiuizer.prefs.PreferenceCategoryEx"

RETIRED_A14_KEYS = {
    "pref_key_system_media_ios_card",
    "pref_key_system_betterpopups_nohide",
    "pref_key_system_betterpopups_delay",
    "pref_key_system_minimalnotifview",
    "pref_key_launcher_nozoomanim",
    "pref_key_system_shortcut_app",
    "pref_key_system_hidestatusbar_whenscreenrecord",
    "pref_key_system_cc_tile_enabled_color_usemonet",
    "pref_key_system_statusbar_icons_atleft_onkeyguard",
    "pref_key_various_memorystats",
    "pref_key_various_appusagestats",
    "pref_key_various_aospnotiflog",
}

CATEGORY_SOURCES = {
    "pref_key_system": ("prefs_system.xml", "@string/system_mods"),
    "pref_key_launcher": ("prefs_launcher.xml", "@string/launcher_title"),
    "pref_key_controls": ("prefs_controls.xml", "@string/controls_mods"),
    "pref_key_various": ("prefs_various.xml", "@string/various_mods"),
}

EXPECTED_SPLITS = {
    "pref_key_system_cat_screen": "prefs_system_screen.xml",
    "pref_key_system_cat_automation": "prefs_system_automation.xml",
    "pref_key_system_cat_audio": "prefs_system_audio.xml",
    "pref_key_system_cat_vibration": "prefs_system_vibration.xml",
    "pref_key_system_cat_toasts": "prefs_system_toasts.xml",
    "pref_key_system_cat_statusbar": "prefs_system_statusbar.xml",
    "pref_key_system_cat_island": "prefs_system_island.xml",
    "pref_key_system_cat_drawer": "prefs_system_drawer.xml",
    "pref_key_system_cat_notifications": "prefs_system_notifications.xml",
    "pref_key_system_cat_qs": "prefs_system_qs.xml",
    "pref_key_system_cat_recents": "prefs_system_recents.xml",
    "pref_key_system_cat_betterpopups": "prefs_system_betterpopups.xml",
    "pref_key_system_cat_floatingwindows": "prefs_system_floatingwindows.xml",
    "pref_key_system_cat_applock": "prefs_system_applock.xml",
    "pref_key_system_cat_lockscreen": "prefs_system_lockscreen.xml",
    "pref_key_system_cat_other": "prefs_system_other.xml",
    "pref_key_launcher_cat_folders": "prefs_launcher_folders.xml",
    "pref_key_launcher_cat_titles": "prefs_launcher_titles.xml",
    "pref_key_launcher_cat_privacyapps": "prefs_launcher_privacyapps.xml",
    "pref_key_launcher_cat_gestures": "prefs_launcher_gestures.xml",
    "pref_key_launcher_cat_bugfixes": "prefs_launcher_bugfixes.xml",
    "pref_key_launcher_cat_dock": "prefs_launcher_dock.xml",
    "pref_key_launcher_cat_other": "prefs_launcher_other.xml",
    "pref_key_controls_cat_fingerprint": "prefs_controls_fingerprint.xml",
    "pref_key_controls_cat_power": "prefs_controls_power.xml",
    "pref_key_controls_cat_volume": "prefs_controls_volume.xml",
    "pref_key_controls_cat_navbar": "prefs_controls_navbar.xml",
    "pref_key_controls_cat_fsg": "prefs_controls_fsg.xml",
    "pref_key_various_cat_general": "prefs_various_general.xml",
    "pref_key_various_cat_package_installer": "prefs_various_package_installer.xml",
    "pref_key_various_cat_security_center": "prefs_various_security_center.xml",
    "pref_key_various_cat_calls": "prefs_various_calls.xml",
    "pref_key_various_cat_settings": "prefs_various_settings.xml",
    "pref_key_various_cat_exclusive": "prefs_various_exclusive.xml",
    "pref_key_system_cat_appearance": "prefs_system_appearance.xml",
    "pref_key_system_cat_capture": "prefs_system_capture.xml",
}

def _signature(element: ET.Element) -> tuple:
    return (
        element.tag,
        tuple(sorted(element.attrib.items())),
        tuple(_signature(child) for child in list(element)),
    )


def _source_search_entries() -> list[dict[str, str]]:
    entries: list[dict[str, str]] = []
    for category, (source_name, category_title) in CATEGORY_SOURCES.items():
        root = read_element(SOURCE_DIR / source_name)
        parents = {child: parent for parent in root.iter() for child in parent}
        for page in root.iter():
            page_key = page.get(ANDROID_KEY)
            if page_key not in EXPECTED_SPLITS:
                continue
            for order, element in enumerate(page.iter()):
                key = element.get(ANDROID_KEY)
                if element.tag == PREFERENCE_CATEGORY or not key or not element.get(ANDROID_TITLE, "").startswith("@"):
                    continue
                if element.get(f"{{{AUTO_NS}}}isPreferenceVisible", "true").lower() == "false":
                    continue
                parent = parents[element]
                section = "" if parent is page else parent.get(ANDROID_TITLE, "")
                entries.append({
                    "title": element.get(ANDROID_TITLE), "key": key,
                    "category": category, "categoryTitle": category_title,
                    "breadcrumbSubTitle": page.get(ANDROID_TITLE),
                    "breadcrumbSubSubTitle": section, "routeSub": page_key, "order": str(order),
                })
    return entries


def _generated_search_entries(index_root: ET.Element) -> list[dict[str, str]]:
    entries: list[dict[str, str]] = []
    for category in list(index_root):
        for group in list(category):
            section_title = ""
            for child in list(group):
                if child.tag == "section":
                    section_title = child.get("title", "")
                    continue
                if child.tag != "mod":
                    raise AssertionError(f"Unexpected search index node: {child.tag}")
                entries.append(
                    {
                        **child.attrib,
                        "category": category.get("key", ""),
                        "categoryTitle": category.get("title", ""),
                        "routeSub": group.get("routeSub", ""),
                        "page": group.get("page", ""),
                        "pageFragment": group.get("pageFragment", ""),
                        "pageTitle": group.get("pageTitle", ""),
                        "breadcrumbSubTitle": group.get("breadcrumbTitle", ""),
                        "breadcrumbSubSubTitle": section_title,
                    }
                )
    return entries


class GeneratePreferenceArtifactsTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls) -> None:
        # Shared files are read-only. CLI/output mutation tests use their own directories.
        cls.fixture = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.fixture.cleanup)
        cls.output_dir = Path(cls.fixture.name) / "res"
        cls.catalog_dir = Path(cls.fixture.name) / "kotlin"
        feature_dir = REPO_ROOT / "app/src/main/java/tv/withaibuild/customiuizer/mods/utils/feature"
        production_generator.generate(SOURCE_DIR, cls.output_dir, cls.catalog_dir, feature_dir)
        cls.xml_dir = cls.output_dir / "xml"
        # These tests exercise the grouping model, not nonexistent generated XML pages.
        cls.pages = {}
        for category in production_generator.CATEGORY_SOURCES:
            cls.pages.update(production_generator._structured_categories(
                category, read_element(SOURCE_DIR / category.source_name)))

    def test_every_structured_category_is_an_exact_single_category_slice(self) -> None:
        found_keys: set[str] = set()
        for category in ("system", "launcher", "controls", "various"):
            source_root = read_element(SOURCE_DIR / f"prefs_{category}.xml")
            for source_category in source_root.iter():
                key = source_category.get(ANDROID_KEY, "")
                if key not in EXPECTED_SPLITS:
                    continue
                found_keys.add(key)
                split_root = self.pages[Path(EXPECTED_SPLITS[key]).stem]
                self.assertEqual(1, len(split_root))
                self.assertEqual(_signature(source_category), _signature(split_root[0]))

        self.assertEqual(set(EXPECTED_SPLITS), found_keys)

    def test_various_groups_preserve_every_real_preference_once(self) -> None:
        source_root = read_element(SOURCE_DIR / "prefs_various.xml")
        source_preferences = [
            _signature(child) for child in source_root.iter()
            if child is not source_root and child.tag != PREFERENCE_CATEGORY
        ]
        generated_preferences: list[tuple] = []
        for page in source_root.iter():
            key = page.get(ANDROID_KEY)
            if key not in EXPECTED_SPLITS:
                continue
            split_root = self.pages[Path(EXPECTED_SPLITS[key]).stem]
            generated_preferences.extend(
                _signature(child) for child in split_root.iter()
                if child is not split_root and child.tag != PREFERENCE_CATEGORY
            )
        standalone_keys = {page[0] for page in production_generator.STANDALONE_PAGES}
        generated_preferences.extend(_signature(child) for child in self.pages["prefs_various_cat"].iter()
                                     if child.get(ANDROID_KEY) in standalone_keys)
        # Directory order and each page slice have separate exact-order assertions.
        self.assertCountEqual(source_preferences, generated_preferences)

    def test_every_dependency_target_remains_in_the_same_lazy_page(self) -> None:
        for output_name in EXPECTED_SPLITS.values():
            root = self.pages[Path(output_name).stem]
            keys = {
                element.get(ANDROID_KEY)
                for element in root.iter()
                if element.get(ANDROID_KEY)
            }
            missing = {
                element.get(ANDROID_DEPENDENCY)
                for element in root.iter()
                if element.get(ANDROID_DEPENDENCY) not in (None, *keys)
            }
            self.assertEqual(set(), missing, output_name)

    def test_category_selectors_are_derived_from_generated_slices(self) -> None:
        for category in CATEGORY_SOURCES:
            suffix = category.removeprefix("pref_key_")
            source = read_element(SOURCE_DIR / f"prefs_{suffix}.xml")
            selector = self.pages[f"prefs_{suffix}_cat"]
            def directory_entries(group):
                for child in group:
                    if child.get(ANDROID_KEY) in EXPECTED_SPLITS or child.tag != PREFERENCE_CATEGORY:
                        yield child.get(ANDROID_KEY), child.get(ANDROID_TITLE)
                    else:
                        yield from directory_entries(child)
            expected = list(directory_entries(source))
            actual = [(child.get(ANDROID_KEY), child.get(ANDROID_TITLE)) for child in selector.iter()
                      if child is not selector and child.tag != PREFERENCE_CATEGORY]
            self.assertEqual(expected, actual)
            self.assertEqual([child.get(ANDROID_TITLE) for child in source],
                             [child.get(ANDROID_TITLE) for child in selector])
            sections = list(selector)
            self.assertTrue(all((child.tag == PREFERENCE_CATEGORY and len(child)) or
                                child.get(ANDROID_KEY) in EXPECTED_SPLITS for child in sections))

    def test_search_index_matches_page_ownership_sections_and_adapter_order(self) -> None:
        entries = _generated_search_entries(ET.parse(self.xml_dir / "mod_search_index.xml").getroot())
        generated = [{key: item.get(key, "") for key in (
            "title", "key", "category", "categoryTitle", "breadcrumbSubTitle",
            "breadcrumbSubSubTitle", "routeSub", "order",
        )} for item in entries if not item["page"]]
        self.assertEqual(_source_search_entries(), generated)
        by_key = {item["key"]: item for item in generated}
        for key, owner, section in (
            ("pref_key_system_volume_ios", "pref_key_system_cat_audio", "@string/settings_ios_volume"),
            ("pref_key_system_volume_ios_compact", "pref_key_system_cat_audio", "@string/settings_ios_volume"),
            ("pref_key_system_recents_ios18_deck", "pref_key_system_cat_recents", "@string/system_ios_desktop_title"),
            ("pref_key_system_recents_ios18_deck_size", "pref_key_system_cat_recents", "@string/system_ios_desktop_title"),
        ):
            self.assertEqual(owner, by_key[key]["routeSub"])
            self.assertEqual(section, by_key[key]["breadcrumbSubSubTitle"])
        for suffix in ("collapsed", "expanded"):
            item = by_key[f"pref_key_system_volumeblur_{suffix}"]
            self.assertEqual("pref_key_system_cat_audio", item["routeSub"])
            self.assertEqual("@string/settings_panel_background", item["breadcrumbSubSubTitle"])
        self.assertEqual("pref_key_various_cat_exclusive", by_key["pref_key_various_disable_miui_daemon"]["routeSub"])

    def test_application_and_network_rules_open_the_existing_pages_directly(self) -> None:
        entries = _generated_search_entries(ET.parse(self.xml_dir / "mod_search_index.xml").getroot())
        directory = {child.get(ANDROID_KEY): child for child in self.pages["prefs_various_cat"].iter()}
        for suffix, controller in (("appbehavior", "System_AppBehavior"), ("wifiauto", "System_WifiAutomatic"),
                                   ("vpnauto", "System_VpnAutoSwitch")):
            key = f"pref_key_system_{suffix}_cat"
            self.assertEqual("tv.withaibuild.customiuizer.prefs.PreferenceEx", directory[key].tag)
            matches = [item for item in entries if item["key"] == key]
            self.assertEqual(1, len(matches))
            self.assertEqual(key, matches[0]["routeSub"])
            self.assertEqual(f"@id/prefs_system_{suffix}", matches[0]["page"])
            self.assertEqual(controller, matches[0]["pageFragment"])
        automation = self.pages["prefs_system_automation"]
        self.assertEqual({"pref_key_system_wifipassword", "pref_key_system_usb_default_function"},
                         {e.get(ANDROID_KEY) for e in automation.iter() if e is not automation and e.tag != PREFERENCE_CATEGORY and e.get(ANDROID_KEY)})

    def test_category_aliases_are_shared_without_overwriting_local_aliases(self) -> None:
        index = ET.parse(self.xml_dir / "mod_search_index.xml").getroot()
        by_category = {category.get("key"): category for category in index}
        self.assertEqual("@string/settings_keywords_controls", by_category["pref_key_controls"].get("keywords"))
        self.assertEqual("@string/settings_keywords_tools", by_category["pref_key_various"].get("keywords"))
        self.assertIsNone(by_category["pref_key_system"].get("keywords"))
        entries = _generated_search_entries(index)
        by_key = {item["key"]: item for item in entries}
        self.assertEqual("@string/settings_keywords_indicator", by_key["pref_key_controls_ios_home_indicator"]["keywords"])
        self.assertEqual("@string/settings_keywords_app_rules", by_key["pref_key_system_appbehavior_brightness"]["keywords"])

    def test_unknown_standalone_directory_link_is_rejected(self) -> None:
        source = ET.Element("PreferenceScreen")
        ET.SubElement(source, "tv.withaibuild.customiuizer.prefs.PreferenceEx",
                      {ANDROID_KEY: "unknown_page", ANDROID_TITLE: "@string/page"})
        with self.assertRaises(ValueError):
            production_generator._structured_categories(production_generator.CATEGORY_SOURCES[3], source)

    def test_island_subpages_preserve_feedback_gesture_keys_and_search_targets(self) -> None:
        entries = _generated_search_entries(ET.parse(self.xml_dir / "mod_search_index.xml").getroot())
        for suffix, keys in (
            ("feedback", [f"pref_key_system_island_feedback_{kind}" for kind in
                          ("dnd", "ringer", "dark", "airplane", "nfc", "hotspot", "torch", "wifi", "data", "bluetooth")]),
            ("live", ["pref_key_system_island_live_call", "pref_key_system_island_live_return"]),
            ("music", ["pref_key_system_island_media_apps", "pref_key_system_island_media_return"]),
            ("effects", ["pref_key_system_island_return_effect"]),
            ("actions", [f"pref_key_system_island_music_{gesture}" for gesture in ("left", "right", "down", "double", "long")]),
        ):
            for key in keys:
                match = [entry for entry in entries if entry["key"] == key]
                self.assertEqual(1, len(match), key)
                self.assertEqual(f"@id/prefs_system_island_{suffix}", match[0]["page"])
                self.assertEqual("System", match[0]["pageFragment"])
                self.assertEqual(f"pref_key_system_island_{suffix}_cat", match[0]["routeSub"])
        source = read_element(SOURCE_DIR / "prefs_system.xml")
        island = next(e for e in source.iter() if e.get(ANDROID_KEY) == "pref_key_system_cat_island")
        self.assertEqual([f"@string/system_island_{name}_group" for name in
                          ("basic", "feedback", "appearance", "interaction")],
                         [e.get(ANDROID_TITLE) for e in island])
        keys = {e.get(ANDROID_KEY) for e in island.iter()}
        self.assertNotIn("pref_key_system_island_waveform_mode", keys)
        music = read_element(SOURCE_DIR / "prefs_system_island_music.xml")
        self.assertNotIn("pref_key_system_island_waveform_mode", {e.get(ANDROID_KEY) for e in music.iter()})
        effects = read_element(SOURCE_DIR / "prefs_system_island_effects.xml")
        wave = next(e for e in effects.iter() if e.get(ANDROID_KEY) == "pref_key_system_island_waveform_mode")
        self.assertIsNone(wave.get("{http://schemas.android.com/apk/res/android}dependency"))
        self.assertEqual("@string/system_island_waveform_mode_summ", wave.get("{http://schemas.android.com/apk/res/android}summary"))
        match = [entry for entry in entries if entry["key"] == "pref_key_system_island_waveform_mode"]
        self.assertEqual(1, len(match))
        self.assertEqual("@id/prefs_system_island_effects", match[0]["page"])
        self.assertEqual("pref_key_system_island_effects_cat", match[0]["routeSub"])
        self.assertIn("pref_key_system_island_layout_cat", keys)
        self.assertIn("pref_key_system_island_notifications_cat", keys)
        self.assertNotIn("pref_key_system_island_waveform", keys)

    def test_every_standalone_preference_is_searchable_with_its_real_page(self) -> None:
        entries = _generated_search_entries(ET.parse(self.xml_dir / "mod_search_index.xml").getroot())
        pages = {item["page"] for item in entries if item["page"]}
        standalone_files = set(preference_sources(SOURCE_DIR)) - {
            SOURCE_DIR.parents[3] / "settings" / name.replace(".xml", ".json") for name in ("prefs_main.xml", *(item[0] for item in CATEGORY_SOURCES.values()))
        }
        self.assertEqual({f"@id/{path.stem}" for path in standalone_files}, pages)
        identities = [(item["category"], item["page"], item["key"]) for item in entries]
        self.assertEqual(len(identities), len(set(identities)))
        for path in standalone_files:
            with self.subTest(page=path.name):
                expected = {
                    element.get(ANDROID_KEY): element.get(ANDROID_TITLE)
                    for element in read_element(path).iter()
                    if element.tag != PREFERENCE_CATEGORY
                    and element.get(ANDROID_KEY)
                    and element.get(f"{{{AUTO_NS}}}isPreferenceVisible", "true").lower() != "false"
                    and element.get(ANDROID_TITLE, "").startswith("@")
                }
                directory = {e.get(ANDROID_KEY): e.get(ANDROID_TITLE)
                             for e in self.pages["prefs_various_cat"].iter() if e.get(ANDROID_KEY)}
                for entry_key, resource, _, _ in production_generator.STANDALONE_PAGES:
                    if resource == path.stem and entry_key in directory:
                        expected[entry_key] = directory[entry_key]
                actual = {item["key"]: item["title"] for item in entries if item["page"] == f"@id/{path.stem}"}
                self.assertEqual(expected, actual)
        hide_wifi = next(item for item in entries if item["key"] == "pref_key_system_statusbaricons_wifi")
        self.assertEqual("@id/prefs_system_hideicons", hide_wifi["page"])
        self.assertEqual("System", hide_wifi["pageFragment"])
        self.assertEqual("pref_key_system_statusbaricons_cat", hide_wifi["routeSub"])
        self.assertEqual("@string/system_statusbaricons_title", hide_wifi["pageTitle"])

    def test_retired_a14_preferences_have_no_source_or_search_entry(self) -> None:
        for path in preference_sources(SOURCE_DIR):
            root = read_element(path)
            attributes = {value for element in root.iter() for value in element.attrib.values()}
            with self.subTest(page=path.name):
                self.assertFalse(RETIRED_A14_KEYS & attributes)

        entries = _generated_search_entries(ET.parse(self.xml_dir / "mod_search_index.xml").getroot())
        searchable = {item["key"] for item in entries}
        self.assertFalse(RETIRED_A14_KEYS & searchable)
        retained = {
            "pref_key_system_hidestatusbar_whenscreenshot",
            "pref_key_system_clock_app",
            "pref_key_system_calendar_app",
            "pref_key_system_notifchannelsettings",
            "pref_key_system_betterpopups_allowfloat",
            "pref_key_system_betterpopups_disablewhenmute",
            "pref_key_launcher_fixanim",
            "pref_key_system_statusbaricons_swap_wifi_mobile",
            "pref_key_various_runningservices",
            "pref_key_various_batteryoptimization",
            "pref_key_various_aospnotif",
        }
        self.assertTrue(retained <= searchable, f"Retained settings missing from search: {retained - searchable}")

    def test_custom_tile_colors_depend_on_the_visible_color_switch(self) -> None:
        root = read_element(SOURCE_DIR / "prefs_system_controlcenter_themestyle.xml")
        preferences = {element.get(ANDROID_KEY): element for element in root.iter() if element.get(ANDROID_KEY)}
        master_key = "pref_key_system_cc_tile_enabled_color"
        self.assertIn(master_key, preferences)
        self.assertNotEqual("false", preferences[master_key].get(f"{{{AUTO_NS}}}isPreferenceVisible", "true"))
        for key in (
            "pref_key_system_cc_tile_enabled_color_custom",
            "pref_key_system_cc_tile_enabled_iconcolor_custom",
        ):
            with self.subTest(key=key):
                self.assertEqual(master_key, preferences[key].get(ANDROID_DEPENDENCY))

    def test_child_presentation_flag_does_not_exclude_a_searchable_setting(self) -> None:
        generator = production_generator
        root = ET.fromstring(f'''<PreferenceScreen xmlns:android="{ANDROID_NS}" xmlns:app="{AUTO_NS}">
            <{PREFERENCE_CATEGORY} android:key="pref_key_system_cat_statusbar" android:title="@string/system_statusbar_title">
                <Preference android:key="pref_key_child" android:title="@string/child" app:child="true" />
            </{PREFERENCE_CATEGORY}>
        </PreferenceScreen>''')
        entries = generator._search_entries(generator.CATEGORY_SOURCES[0], root)
        self.assertEqual(["pref_key_child"], [item["key"] for item in entries])
        self.assertEqual("pref_key_system_cat_statusbar", entries[0]["routeSub"])

        page = root[0]
        section = ET.SubElement(page, PREFERENCE_CATEGORY, {ANDROID_TITLE: "@string/section"})
        ET.SubElement(section, "Preference", {ANDROID_KEY: "nested", ANDROID_TITLE: "@string/nested"})
        ET.SubElement(page, "Preference", {ANDROID_KEY: "sibling", ANDROID_TITLE: "@string/sibling"})
        hidden = ET.SubElement(page, PREFERENCE_CATEGORY, {
            ANDROID_TITLE: "@string/hidden", f"{{{AUTO_NS}}}state": "2",
        })
        ET.SubElement(hidden, "Preference", {ANDROID_KEY: "dependent", ANDROID_TITLE: "@string/dependent"})
        entries = {item["key"]: item for item in generator._search_entries(generator.CATEGORY_SOURCES[0], root)}
        self.assertEqual("@string/section", entries["nested"]["breadcrumbSubSubTitle"])
        self.assertNotIn("breadcrumbSubSubTitle", entries["sibling"])
        self.assertNotIn("breadcrumbSubSubTitle", entries["dependent"])

    def test_generation_is_byte_for_byte_deterministic(self) -> None:
        expected_paths = {
            "res/xml/mod_search_index.xml", "res/values/compose_pages.xml",
            "kotlin/tv/withaibuild/customiuizer/prefs/ComposeSettingsPages.kt",
            "kotlin/tv/withaibuild/customiuizer/utils/CurrentPreferenceCatalog.kt",
        }
        def snapshot(root):
            files = {path.relative_to(root).as_posix(): path.read_bytes()
                     for path in root.rglob("*") if path.is_file()}
            self.assertEqual(expected_paths, files.keys(), "all runtime artifacts must be generated")
            self.assertTrue(all(files.values()), "generated artifacts must not be empty")
            return files
        baseline = snapshot(Path(self.fixture.name))
        with tempfile.TemporaryDirectory() as directory:
            for name in ("first", "second"):
                output = Path(directory) / name
                subprocess.run(
                    [sys.executable, str(GENERATOR), "--source-dir", str(SOURCE_DIR),
                     "--output-dir", str(output / "res"), "--catalog-output", str(output / "kotlin"),
                     "--java-dir", str(REPO_ROOT / "app/src/main/java/tv/withaibuild/customiuizer/mods/utils/feature")],
                    cwd=REPO_ROOT, check=True,
                )
                self.assertEqual(baseline, snapshot(output))

    def test_runtime_uses_only_the_generated_index_and_build_wires_generation(self) -> None:
        helpers = (
            REPO_ROOT
            / "app/src/main/java/tv/withaibuild/customiuizer/utils/Helpers.kt"
        ).read_text(encoding="utf-8")
        build_script = (REPO_ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn("res.getXml(R.xml.mod_search_index)", helpers)
        self.assertNotIn("parsePrefXml(context", helpers)
        self.assertIn("generatePreferenceArtifacts", build_script)
        for output in ("resourcesOutputDirectory", "catalogOutputDirectory"):
            self.assertIn(f"GeneratePreferenceArtifacts::{output}", build_script)
        self.assertIn("--catalog-output", build_script)
        self.assertIn("generatedPreferenceCatalogDir", build_script)
        self.assertIn("variant.sources.res!!.addGeneratedSourceDirectory", build_script)
        self.assertIn("variant.sources.kotlin!!.addGeneratedSourceDirectory", build_script)
        self.assertNotIn("afterEvaluate", build_script)

        expected_files = {"mod_search_index.xml"}
        self.assertEqual(expected_files, {path.name for path in self.xml_dir.glob("*.xml")})

    def test_catalog_is_generated_from_settings_and_feature_keys(self) -> None:
        catalog = (self.catalog_dir / "tv/withaibuild/customiuizer/utils/CurrentPreferenceCatalog.kt").read_text(encoding="utf-8")
        self.assertIn("internal object CurrentPreferenceCatalog", catalog)
        self.assertIn('"pref_key_miuizer_launchericon"', catalog)
        self.assertIn('"pref_key_system_strong_toast_mode"', catalog)
        self.assertIn("val VALUE_TYPES: Map<String, PreferenceValueType>", catalog)
        self.assertIn("PreferenceValueType.BOOLEAN", catalog)
        self.assertIn("PreferenceValueType.STRING_SET", catalog)
        self.assertIn('"pref_key_system_island_live_kinds" to PreferenceValueType.STRING_SET', catalog)
        for key in ("pref_key_system_calendar_app", "pref_key_controls_powerdt_action"):
            self.assertIn(f'"{key}"', catalog)
            self.assertNotIn(f'"{key}" to PreferenceValueType.BOOLEAN', catalog)
        self.assertNotIn('"pref_key_..."', catalog)
        self.assertNotIn("val ALL_VALID_KEYS", catalog)
        for retired_key in RETIRED_A14_KEYS:
            with self.subTest(key=retired_key):
                self.assertNotIn(f'"{retired_key}"', catalog)

    def test_scoped_feature_inputs_preserve_the_full_source_catalog(self) -> None:
        java_dir = REPO_ROOT / "app/src/main/java"
        feature_dir = java_dir / "tv/withaibuild/customiuizer/mods/utils/feature"
        catalogs = []
        with tempfile.TemporaryDirectory() as directory:
            for name, source in (("full", java_dir), ("scoped", feature_dir)):
                output = Path(directory) / name
                subprocess.run(
                    [sys.executable, str(GENERATOR), "--source-dir", str(SOURCE_DIR),
                     "--output-dir", str(output / "res"), "--catalog-output", str(output / "kotlin"),
                     "--java-dir", str(source)],
                    cwd=REPO_ROOT, check=True,
                )
                catalogs.append((output / "kotlin/tv/withaibuild/customiuizer/utils/CurrentPreferenceCatalog.kt").read_bytes())
        self.assertEqual(catalogs[0], catalogs[1],
                         "Feature preference keys outside the declared Gradle input would be lost")


if __name__ == "__main__":
    unittest.main()
