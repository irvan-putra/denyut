import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import pytest  # noqa: E402

from denyut.models import EchoBackend, OpenAICompatibleBackend  # noqa: E402


def test_echo_backend():
    b = EchoBackend()
    assert "placeholder" in b.complete("sys", [], "hi")


def test_openai_backend_requires_key(monkeypatch):
    monkeypatch.delenv("DENYUT_API_KEY", raising=False)
    b = OpenAICompatibleBackend("http://127.0.0.1:9/v1", "m")
    with pytest.raises(RuntimeError, match="DENYUT_API_KEY"):
        b.complete("sys", [], "hi")


def test_build_backend_reads_the_config():
    from denyut.models import build_backend

    assert build_backend({"model": {"backend": "none"}}) is None
    assert isinstance(build_backend({"model": {"backend": "echo"}}), EchoBackend)
    built = build_backend(
        {"model": {"backend": "openai-compatible", "base_url": "http://x/v1"}}
    )
    assert isinstance(built, OpenAICompatibleBackend)
    assert built.base_url == "http://x/v1"
    with pytest.raises(ValueError, match="unknown model backend"):
        build_backend({"model": {"backend": "telepathy"}})
