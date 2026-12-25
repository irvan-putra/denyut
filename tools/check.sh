#!/bin/sh
# Every check this repository runs, in one place, so the local command and the CI job cannot
# drift apart. Each step fails the script.
#
#   sh tools/check.sh
#
# The tools come from requirements-dev.txt; CI installs that file first.
set -eu

echo "== ruff (lint)"
ruff check tools tests denyut

echo "== ruff (format)"
ruff format --check tools tests denyut

echo "== pyright"
pyright

echo "== pytest under coverage"
coverage run --source=tools,denyut -m pytest -q
coverage report --show-missing --fail-under=100

# The one JavaScript step: bombadil drives the site in a real browser and fails when a page
# throws, logs an error or answers 4xx, which nothing in the Python suite can see. tools/bootstrap.js
# holds the version it fetches and checks the download against its sha256.
echo "== bombadil (property-based run over the site)"
node tools/bootstrap.js --quiet
node tools/bombadil_check.js
