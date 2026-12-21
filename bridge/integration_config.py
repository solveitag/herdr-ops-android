"""Pure validation for the proposed portable, non-secret integration configuration.

No files, environment variables, credentials or network calls are accessed here.
Used by the scoped integration catalog, snapshots and foreground polling.
"""
import json
import re

MAX_CONFIG_CHARS = 16384


class ConfigError(ValueError):
    """Invalid configuration. Never include the submitted values in the error."""


def _has_keys(value, *keys):
    return isinstance(value, dict) and set(value) == set(keys)


def _project(value):
    return (isinstance(value, str) and 1 <= len(value) <= 120
            and value == value.strip(' ') and value != 'All'
            and not re.search(r'[\x00-\x1f\x7f-\x9f\ud800-\udfff]', value))


def parse_integration_config(raw):
    """Return None for a missing file; otherwise validate the entire JSON document."""
    if raw is None:
        return None

    def invalid():
        return ConfigError('Invalid integration configuration')

    if not isinstance(raw, str) or len(raw) > MAX_CONFIG_CHARS:
        raise invalid()
    try:
        config = json.loads(raw)
    except (ValueError, RecursionError):
        raise invalid() from None
    if (not _has_keys(config, 'version', 'linear', 'github')
            or type(config['version']) not in (int, float) or config['version'] != 1):
        raise invalid()

    linear = config['linear']
    if not _has_keys(linear, 'team', 'projects'):
        raise invalid()
    team, projects = linear['team'], linear['projects']
    if not isinstance(team, str) or not re.fullmatch(r'[A-Z][A-Z0-9]{1,11}', team):
        raise invalid()
    if (not isinstance(projects, list) or not 1 <= len(projects) <= 20
            or not all(_project(p) for p in projects) or len(set(projects)) != len(projects)):
        raise invalid()

    github = config['github']
    if github is not None:
        if not _has_keys(github, 'repository', 'project') or github['project'] not in projects:
            raise invalid()
        repo = github['repository']
        if not isinstance(repo, str) or not re.fullmatch(
            r'[a-z0-9](?:[a-z0-9-]{0,37}[a-z0-9])?/[a-z0-9._-]{1,100}', repo
        ) or repo.split('/')[1] in ('.', '..'):
            raise invalid()
    return config
