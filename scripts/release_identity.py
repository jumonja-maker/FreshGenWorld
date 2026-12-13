"""The pinned Minecraft 26.3 release gates require evidence from their actual GitHub Actions run."""
import os
import re


def release_sha(*, publish=True):
    required = ['GITHUB_SHA']
    if publish:
        required.extend(('GITHUB_SERVER_URL', 'GITHUB_REPOSITORY', 'GITHUB_RUN_ID'))
    missing = [key for key in required if not os.environ.get(key, '').strip()]
    if missing:
        raise SystemExit('Archived Minecraft 26.3 release gate requires GitHub Actions evidence. '
                         f'Missing {", ".join(missing)}. For the current local build, '
                         'run python scripts/validate_terrain_repair.py --help.')
    sha = os.environ['GITHUB_SHA']
    if not re.fullmatch(r'[0-9a-f]{40}', sha):
        raise SystemExit('Expected GITHUB_SHA to identify the full 40-character source commit.')
    return sha
