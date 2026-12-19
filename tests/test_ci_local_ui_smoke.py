"""The emulator UI smoke, held to its own parsing and its own failures.

adb is replaced by a fake that returns a canned hierarchy, so these run
anywhere: they check what the script does with a tree, not what a device
draws.
"""

import importlib.util
import os
import sys
import xml.etree.ElementTree as ET

import pytest

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)

_spec = importlib.util.spec_from_file_location(
    "ci_local_ui_smoke", os.path.join(ROOT, "tools", "ci-local-ui-smoke.py")
)
smoke = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(smoke)


def tree(xml):
    return ET.fromstring(xml)


HIERARCHY = """<hierarchy>
  <node text="Denyut" bounds="[0,0][1080,200]" />
  <node text="" content-desc="Settings" bounds="[0,200][1080,300]" />
  <node text="" scrollable="true" bounds="[0,300][1080,2000]" />
</hierarchy>"""


def test_text_lookups_read_the_tree():
    root = tree(HIERARCHY)
    assert smoke.nodes(root, "Denyut")[0].attrib["bounds"] == "[0,0][1080,200]"
    assert smoke.nodes(root, "Nope") == []
    assert smoke.assert_text(root, "Denyut") is not None
    assert smoke.contains(root, "Settings")
    assert not smoke.contains(root, "Nothing here")
    assert smoke.assert_contains(root, "Sett") is not None


def test_a_missing_text_is_a_failure_with_diagnostics(capsys):
    root = tree(HIERARCHY)
    with pytest.raises(AssertionError):
        smoke.assert_text(root, "Missing")
    assert "UI_DIAG_BEGIN" in capsys.readouterr().out
    with pytest.raises(AssertionError):
        smoke.assert_contains(root, "Missing")


def test_bounds_are_read_and_bad_ones_refused():
    node = tree('<node text="a" bounds="[10,20][110,220]"/>')
    assert smoke.parse_bounds(node) == (10, 20, 110, 220)
    with pytest.raises(AssertionError):
        smoke.parse_bounds(tree('<node text="a" bounds="nonsense"/>'))
    with pytest.raises(AssertionError):
        smoke.parse_bounds(tree('<node text="a" bounds="[10,20][10,220]"/>'))


def test_the_tap_target_minimum_comes_from_the_density():
    assert smoke.minimum_tap_target_pixels("Physical density: 480") == 144
    assert (
        smoke.minimum_tap_target_pixels("Physical density: 160\nOverride density: 420")
        == 126
    )
    with pytest.raises(AssertionError):
        smoke.minimum_tap_target_pixels("no density here")
    with pytest.raises(AssertionError):
        smoke.minimum_tap_target_pixels("Physical density: 99999")


def test_a_node_is_tall_enough_to_tap_or_it_is_not():
    assert smoke.tap_target_has_minimum_height(tree('<node bounds="[0,0][100,60]"/>'))
    assert not smoke.tap_target_has_minimum_height(
        tree('<node bounds="[0,0][100,20]"/>')
    )
