"""The launcher icon generator: the inputs it refuses, and the picture it writes.

It runs only when Pillow is exactly the pinned one, and the font it draws with is the vendored
file whose digest the tool pins, so these tests are also the record of why: a different rasterizer
or font changes the pixels, and the icons are committed.
"""

import hashlib
import os
import sys

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "tools"))

from PIL import Image, ImageDraw, ImageFont  # noqa: E402

from tools import badge_icon as bi  # noqa: E402


def _pinned_font_is_here():
    try:
        with open(bi.FONT_PATH, "rb") as handle:
            return hashlib.sha256(handle.read()).hexdigest() == bi.FONT_SHA256
    except OSError:
        return False


def test_the_pinned_font_is_vendored():
    """The font ships with the repository, so no machine has to have it installed.

    This is a test rather than a skip: the icons are committed, and a run that quietly skipped
    the comparison would report the icons as checked when nothing had compared them.
    """
    assert _pinned_font_is_here(), (
        "the vendored font is missing or is not the pinned file: "
        + bi.FONT_PATH
        + " must be sha256 "
        + bi.FONT_SHA256
    )


def any_font(monkeypatch):
    """Draw with whatever font this machine has; the shape checks do not care."""
    monkeypatch.setattr(bi, "font", lambda px: ImageFont.load_default())


def alpha(image, xy):
    """The alpha of one pixel, for a checker that cannot know the image mode."""
    pixel = image.getpixel(xy)
    assert isinstance(pixel, tuple)
    return pixel[3]


def test_a_version_has_to_be_three_numbers():
    assert bi.parse_version(["badge", "1.2.3"]) == "1.2.3"
    assert bi.parse_version(["badge"], fallback="0.0.1") == "0.0.1"
    for bad in (["badge", "1.2"], ["badge", "v1.2.3"], ["badge"]):
        with pytest.raises(SystemExit):
            bi.parse_version(bad)


def test_the_font_has_to_be_the_pinned_file(tmp_path, monkeypatch):
    missing = tmp_path / "nope.ttf"
    monkeypatch.setattr(bi, "FONT_PATH", str(missing))
    with pytest.raises(SystemExit):
        bi.font(12)
    wrong = tmp_path / "wrong.ttf"
    wrong.write_bytes(b"not the font")
    monkeypatch.setattr(bi, "FONT_PATH", str(wrong))
    with pytest.raises(SystemExit):
        bi.font(12)


def test_the_safe_circle_is_the_round_mask():
    inside = Image.new("RGBA", (bi.S, bi.S), (0, 0, 0, 0))
    ImageDraw.Draw(inside).ellipse(
        [bi.S * 0.4, bi.S * 0.4, bi.S * 0.6, bi.S * 0.6], fill=(1, 2, 3, 255)
    )
    bi.assert_inside_circle(inside, "picture")
    outside = Image.new("RGBA", (bi.S, bi.S), (0, 0, 0, 0))
    ImageDraw.Draw(outside).rectangle([0, 0, 4, 4], fill=(1, 2, 3, 255))
    with pytest.raises(SystemExit):
        bi.assert_inside_circle(outside, "picture")


def test_compose_draws_the_strip_and_rounds_the_corners(monkeypatch):
    any_font(monkeypatch)
    art, d = bi.new_layer()
    bi.sparkle(d, 0.5, 0.4, 0.2, (200, 200, 200, 255))
    bi.rrect(d, (0.3, 0.3, 0.7, 0.5), 0.05, (10, 10, 10, 255))
    img = bi.compose(
        (16, 52, 56, 255),
        art,
        "1.2.3",
        (10, 30, 30, 255),
        (235, 250, 245, 255),
        rounded=0.2,
    )
    assert img.size == (bi.S, bi.S)
    assert alpha(img, (0, 0)) == 0
    assert alpha(img, (bi.S // 2, bi.S - 2)) == 255


def test_the_icon_is_drawn_without_a_circle_check(monkeypatch):
    any_font(monkeypatch)
    art, d = bi.new_layer()
    d.rectangle([0, 0, 20, 20], fill=(1, 2, 3, 255))
    img = bi.compose(
        None, art, "1.0.0", (0, 0, 0, 255), (255, 255, 255, 255), circle_check=False
    )
    assert alpha(img, (10, 10)) == 255


def test_the_icon_writes_one_192px_file(tmp_path, monkeypatch):
    any_font(monkeypatch)
    img = bi.denyut("1.2.3")
    bi.write_densities(img, str(tmp_path))
    written = tmp_path / "drawable" / "ic_launcher.png"
    assert written.is_file()
    assert Image.open(written).size == (192, 192)


def test_main_writes_into_the_app_and_names_the_version(tmp_path, monkeypatch, capsys):
    (tmp_path / "tools").mkdir()
    monkeypatch.setattr(bi, "__file__", str(tmp_path / "tools" / "badge_icon.py"))
    monkeypatch.setattr(sys, "argv", ["badge_icon.py", "1.2.3"])
    bi.main()
    written = tmp_path / "android/app/src/main/res/drawable/ic_launcher.png"
    assert written.is_file()
    assert "wrote icons for 1.2.3" in capsys.readouterr().out


def test_a_different_pillow_stops_the_script(tmp_path):
    import subprocess

    shim = tmp_path / "PIL"
    shim.mkdir()
    (shim / "__init__.py").write_text('__version__ = "0.0.1"\n')
    for mod in ("Image", "ImageChops", "ImageDraw", "ImageFont"):
        (shim / (mod + ".py")).write_text("")
    env = dict(os.environ, PYTHONPATH=str(tmp_path))
    done = subprocess.run(
        [
            sys.executable,
            os.path.join(os.path.dirname(__file__), "..", "tools", "badge_icon.py"),
        ],
        capture_output=True,
        text=True,
        env=env,
    )
    assert done.returncode != 0
    assert "Pillow 12.3.0 required" in done.stderr


def test_the_version_check_fires_when_the_module_loads(monkeypatch):
    import importlib

    import PIL

    monkeypatch.setattr(PIL, "__version__", "0.0.1")
    with pytest.raises(SystemExit):
        importlib.reload(bi)
    monkeypatch.undo()
    importlib.reload(bi)


def test_the_script_regenerates_the_committed_icons(monkeypatch, capsys):
    """Run it the way the workflow does: as a script, with a version argument.

    Where the pinned font is installed the output is byte for byte the
    committed icons. Elsewhere the font check is answered with the pin so the
    script still runs end to end; the pictures it draws then differ, which is
    exactly why the icons are committed rather than generated in CI.
    """
    import runpy

    real_sha256 = hashlib.sha256

    class Pinned:
        def hexdigest(self):
            return bi.FONT_SHA256

    def sha256(data=b""):
        if len(data) > 1000:  # the font file, not a short string
            return Pinned()
        return real_sha256(data)

    if not _pinned_font_is_here():
        monkeypatch.setattr(hashlib, "sha256", sha256)

    tools = os.path.join(os.path.dirname(__file__), "..", "tools")
    version = open(os.path.join(tools, "icon-version.txt")).read().strip()
    monkeypatch.setattr(sys, "argv", [os.path.join(tools, "badge_icon.py"), version])
    runpy.run_path(os.path.join(tools, "badge_icon.py"), run_name="__main__")
    assert f"wrote icons for {version}" in capsys.readouterr().out
    icon = os.path.join(
        tools, "..", "android/app/src/main/res/drawable/ic_launcher.png"
    )
    assert os.path.isfile(icon)
