"""Patch a local copy of the current SVO settings, preserving other owners' edits byte-for-byte."""
from pathlib import Path
import argparse
import re
import tomllib


def replace_one(data: bytes, pattern: bytes, replacement: bytes) -> bytes:
    matches = list(re.finditer(pattern, data, re.MULTILINE))
    if len(matches) != 1:
        raise ValueError(f'Expected exactly one {pattern!r} in the current config')
    start, end = matches[0].span('value')
    return data[:start] + replacement + data[end:]


def properties(data: bytes) -> bytes:
    return replace_one(data, rb'^[ \t]*spawn-protection[ \t]*=[ \t]*(?P<value>\d+)[ \t]*\r?$', b'0')


def switches(data: bytes, section: str, values: dict[str, bool]) -> bytes:
    before = tomllib.loads(data.decode('utf-8-sig'))
    expected = before
    for part in section.split('.'):
        expected = expected[part]
    for key, enabled in values.items():
        if type(expected[key]) is not bool:
            raise ValueError(f'Unexpected type for {section}.{key}')
        pattern = rb'^[ \t]*' + key.encode() + rb'[ \t]*=[ \t]*(?P<value>true|false)(?=[ \t]*(?:#.*)?\r?$)'
        data = replace_one(data, pattern, b'true' if enabled else b'false')
        expected[key] = enabled
    if tomllib.loads(data.decode('utf-8-sig')) != before:
        raise ValueError('Unrelated setting changed')
    return data


def warfare(data: bytes, *, game: bool) -> bytes:
    # The game's tag sets are supplied by SBW and Superb Extras. Never enable the unlimited mode.
    data = switches(data, 'vehicle.collision', {
        'collision_destroy_soft_blocks': game,
        'collision_destroy_normal_blocks': game,
        'collision_destroy_hard_blocks': game,
        'collision_destroy_blocks_beastly': False,
    })
    explosions = {'explosion_destroy': game, 'extra_explosion_effect': game}
    if game:
        # With Superb Extras test.10, false also allows the owner to trip a mine.
        explosions['friendly_mines'] = False
    return switches(data, 'explosion', explosions)


def lobby_drones(data: bytes) -> bytes:
    return switches(data, 'explosions', {'strikeDronesBreakBlocks': False, 'pilotedDronesBreakBlocks': False})


def game_drones(data: bytes) -> bytes:
    """Keep local settings and comments. Change only Skyfront's team damage filter."""
    expected = tomllib.loads(data.decode('utf-8-sig'))
    if expected['teams']['droneProtection'] not in ('OFF', 'TEAM', 'FRIENDLY_FIRE'):
        raise ValueError('Unknown teams.droneProtection')
    expected['teams']['droneProtection'] = 'OFF'
    updated = replace_one(
        data,
        rb'^[ \t]*droneProtection[ \t]*=[ \t]*"(?P<value>OFF|TEAM|FRIENDLY_FIRE)"(?=[ \t]*(?:#.*)?\r?$)',
        b'OFF',
    )
    if tomllib.loads(updated.decode('utf-8-sig')) != expected:
        raise ValueError('Unrelated setting changed')
    return updated


def shop_loadouts(data: bytes, *, game: bool) -> bytes:
    """Set only the root SvoShop flag. Keep the existing economy, backend and S3 settings."""
    expected = tomllib.loads(data.decode('utf-8-sig'))
    if expected.get('serverEnabled', True) is not game:
        raise ValueError('SvoShop serverEnabled does not match the selected server role')
    key = 'offerLoadoutsOnRespawn'
    value = b'true' if game else b'false'
    pos = 3 if data.startswith(b'\xef\xbb\xbf') else 0
    if key in expected:
        if type(expected[key]) is not bool:
            raise ValueError(f'Unexpected type for {key}')
        data = data[:pos] + replace_one(data[pos:], rb'^[ \t]*offerLoadoutsOnRespawn[ \t]*=[ \t]*(?P<value>true|false)(?=[ \t]*(?:#.*)?\r?$)', value)
    else:
        newline = b'\r\n' if b'\r\n' in data else b'\n'
        data = data[:pos] + b'offerLoadoutsOnRespawn = ' + value + newline + data[pos:]
    expected[key] = game
    if tomllib.loads(data.decode('utf-8-sig')) != expected:
        raise ValueError('Unrelated setting changed')
    return data


def tab_groups(data: bytes) -> bytes:
    # Only replace the name token. Keep prefix, squad, headers, sponsors, ordering and other groups.
    for role in (b'lobby', b'game'):
        start = re.compile(rb'^- name:[ \t]*' + role + rb'[ \t]*\r?$', re.M)
        names = list(start.finditer(data))
        if len(names) != 1:
            raise ValueError(f'Expected exactly one TAB group {role!r}')
        offset = names[0].end()
        next_group = re.search(rb'^- ', data[offset:], re.M)
        end = offset + next_group.start() if next_group else len(data)
        group = replace_one(
            data[offset:end],
            rb'^[ \t]+format:[ \t]+[^\r\n]*?(?P<value>(?:<svo_team_color>)?%username%|<svo_colored_name>)',
            b'<svo_colored_name>',
        )
        data = data[:offset] + group + data[end:]
    return data


PATCHES = {
    'lobby.properties': properties,
    'game.properties': properties,
    'lobby.sbw.toml': lambda data: warfare(data, game=False),
    'game.sbw.toml': lambda data: warfare(data, game=True),
    'lobby.sky.toml': lobby_drones,
    'tab_groups.yml': tab_groups,
}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    parser.add_argument('out', type=Path)
    parser.add_argument('--shop-only', action='store_true', help='Stage game.shop.toml and lobby.shop.toml only')
    args = parser.parse_args()
    if args.source.resolve() == args.out.resolve():
        parser.error('Write into a separate staging directory')
    args.out.mkdir(parents=True, exist_ok=True)
    patches = PATCHES.copy()
    if (args.source / 'game.sky.toml').exists():
        patches['game.sky.toml'] = game_drones
    if args.shop_only:
        patches = {'game.shop.toml': lambda data: shop_loadouts(data, game=True),
                   'lobby.shop.toml': lambda data: shop_loadouts(data, game=False)}
    for name, patch in patches.items():
        original = (args.source / name).read_bytes()
        updated = patch(original)
        if patch(updated) != updated:
            raise ValueError(f'Non-idempotent patch for {name}')
        (args.out / name).write_bytes(updated)
        print(name, 'changed' if original != updated else 'unchanged')
