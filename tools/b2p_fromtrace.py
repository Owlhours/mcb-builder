#!/usr/bin/env python3
"""b2p_fromtrace.py TRACE.mcbt OUT.b2p[.gz] [--summary]

Converts one MCB replay trace (.mcbt, written by the headless runs with MCB_REPLAY=<dir>; format: 16-byte prelude
'MCBT', u32 header length at byte 8, JSON header, 8-aligned column data, all gzipped) into a B2P "execution trace"
(SPEC §2.3 text form): what MCB's old planner actually did, in the binary world of SPEC §1, for the validator's model
and the today report (mcb.b2p.ExecReport). Stdlib only.

Mapping (one B2P step per event, in trace order; blocks and player rows are on the same clock, so they merge by tick,
a tick's block changes before the player row of that tick):
  bot placement of a solid block into a solid-class schematic cell      -> PUT x y z SCHEM
  the same for an attached-class schematic cell (torch, button, ...)    -> ATTACH x y z sx sy sz (support from the state)
  a temporary block put up (blocks row flagged TEMP: Trace.Sink.temp, or  -> LIFT_UP x y z    + meta kind=mcbscaf
    a plan row temp_up for that cell within 40 ticks)
  a temporary block gone (taken down, collapsed, broken)                 -> LIFT_DOWN x y z  + meta kind=mcbscaf
  a durable block gone (schematic, attached, terrain or stray)           -> BREAK x y z      + meta what=schem|attach|terrain|other   (extension)
  a durable block put where no schematic cell is (strays, levelling)     -> PLACE x y z      + meta cause=...                         (extension)
  the bot's feet cell changed while on the ground                       -> MOVE x y z  (x, z floored, y = ceil(feet y - 0.001):
                                                                           a slab or carpet is a full cube in the model)
  schematic cells already solid at tick 0                                -> PUT/ATTACH with meta kind=preplaced, first
Excluded-class cells (SPEC §1.6) are listed as `excl` and their placements are dropped (counted in the summary).
Every non-MOVE step carries `meta i t=<tick> cause=<cause>`. Events outside the working box are dropped (counted).

The block classes come from the state name (the trace has names only, not MCB's StateInfo tables), so they are an
approximation of SPEC §1.6: see classify() below. Coordinates are relative to the build origin (the trace's).
"""
import gzip, json, math, struct, sys

_FMT = {'u32': 'I', 'i32': 'i', 'f32': 'f', 'u8': 'B', 'i8': 'b', 'u16': 'H', 'i16': 'h'}
_W = {'u32': 4, 'i32': 4, 'f32': 4, 'u8': 1, 'i8': 1, 'u16': 2, 'i16': 2}


def read_mcbt(path):
    with gzip.open(path) as g:
        pre = g.read(16)
        if pre[:4] != b'MCBT':
            raise ValueError(f'{path}: not an .mcbt trace')
        hl = struct.unpack_from('<I', pre, 8)[0]
        header = json.loads(g.read(hl).decode())
        g.read((8 - (16 + hl) % 8) % 8)
        data = g.read()
    return header, data


def cols(header, data, name):
    m = header['streams'][name]
    out = {c['name']: [] for c in m['columns']}
    for ck in m['chunks']:
        for c, (off, nb) in zip(m['columns'], ck['cols']):
            if nb:
                out[c['name']].extend(struct.unpack_from('<%d%s' % (nb // _W[c['type']], _FMT[c['type']]), data, off))
    return out


# ------------------------------------------------------------------ block classes (approximate SPEC §1.6)
AIRLIKE = {'air', 'cave_air', 'void_air', 'water', 'lava', 'bubble_column', 'light', 'structure_void', 'fire', 'soul_fire',
           'short_grass', 'grass', 'tall_grass', 'fern', 'large_fern', 'dead_bush', 'seagrass', 'tall_seagrass', 'kelp',
           'kelp_plant', 'vine', 'glow_lichen', 'sculk_vein', 'cobweb', 'sugar_cane', 'sweet_berry_bush', 'nether_wart',
           'cave_vines', 'cave_vines_plant', 'twisting_vines', 'twisting_vines_plant', 'weeping_vines',
           'weeping_vines_plant', 'hanging_roots', 'spore_blossom', 'small_dripleaf', 'big_dripleaf_stem', 'tripwire',
           'tripwire_hook', 'redstone_wire', 'lever', 'torch', 'wall_torch', 'soul_torch', 'soul_wall_torch',
           'redstone_torch', 'redstone_wall_torch', 'copper_torch', 'copper_wall_torch', 'brown_mushroom', 'red_mushroom',
           'crimson_fungus', 'warped_fungus', 'crimson_roots', 'warped_roots', 'nether_sprouts', 'wheat', 'carrots',
           'potatoes', 'beetroots', 'melon_stem', 'pumpkin_stem', 'attached_melon_stem', 'attached_pumpkin_stem',
           'torchflower_crop', 'pitcher_crop', 'pink_petals', 'wildflowers', 'leaf_litter', 'frogspawn', 'rail',
           'powered_rail', 'detector_rail', 'activator_rail', 'pale_hanging_moss', 'resin_clump', 'bush', 'firefly_bush',
           'short_dry_grass', 'tall_dry_grass', 'dandelion', 'poppy', 'blue_orchid', 'allium', 'azure_bluet',
           'oxeye_daisy', 'cornflower', 'lily_of_the_valley', 'wither_rose', 'torchflower', 'sunflower', 'lilac',
           'rose_bush', 'peony', 'pitcher_plant', 'open_eyeblossom', 'closed_eyeblossom', 'nether_portal', 'end_portal',
           'end_gateway', 'moving_piston'}
AIRLIKE_SUFFIX = ('_button', '_sign', '_wall_sign', '_hanging_sign', '_wall_hanging_sign', '_pressure_plate',
                  '_banner', '_wall_banner', '_sapling', '_tulip', '_coral', '_coral_fan', '_coral_wall_fan', 'propagule')
# two-part, late, fluid or machine kinds MCB keeps out of a plan (SPEC §1.6 excluded)
EXCL_SUFFIX = ('_door', '_bed')
EXCL = {'water', 'lava', 'tnt', 'piston', 'sticky_piston', 'piston_head', 'moving_piston', 'sunflower', 'lilac', 'rose_bush',
        'peony', 'tall_grass', 'large_fern', 'pitcher_plant', 'tall_seagrass', 'small_dripleaf', 'big_dripleaf',
        'big_dripleaf_stem', 'vine', 'glow_lichen', 'sculk_vein', 'cobweb', 'light', 'structure_void', 'fire', 'soul_fire',
        'bubble_column', 'kelp', 'kelp_plant', 'seagrass', 'cave_vines', 'cave_vines_plant', 'weeping_vines',
        'weeping_vines_plant', 'twisting_vines', 'twisting_vines_plant', 'hanging_roots', 'spore_blossom',
        'pale_hanging_moss', 'resin_clump', 'nether_portal', 'end_portal', 'end_gateway', 'chorus_flower', 'chorus_plant',
        # game-master blocks MCB never places (the judge exempts them)
        'structure_block', 'jigsaw', 'command_block', 'chain_command_block', 'repeating_command_block', 'barrier',
        'test_block', 'test_instance_block'}
FACING = {'north': (0, 0, -1), 'south': (0, 0, 1), 'west': (-1, 0, 0), 'east': (1, 0, 0)}


def split(name):
    """'minecraft:oak_door[facing=north,half=upper]' -> ('oak_door', {'facing': 'north', 'half': 'upper'})"""
    base, props = name, {}
    if '[' in name:
        base, rest = name.split('[', 1)
        for kv in rest.rstrip(']').split(','):
            if '=' in kv:
                k, v = kv.split('=', 1)
                props[k] = v
    return base.split(':')[-1], props


def solid(name):
    """Solid in the binary world: the block has a collision box (approximated by name)."""
    b, p = split(name)
    if b in AIRLIKE or b.endswith(AIRLIKE_SUFFIX):
        return False
    if b == 'snow' and p.get('layers', '1') == '1':
        return False
    return True


def classify(name):
    """Target class of a schematic state: ('solid', None) | ('attached', (dx, dy, dz) towards the support) |
    ('excluded', None). Ceiling mounts are excluded (lead decision Q-5)."""
    b, p = split(name)
    if b in EXCL or b.endswith(EXCL_SUFFIX):
        return 'excluded', None
    if b == 'lantern' or b == 'soul_lantern' or b == 'copper_lantern' or b.endswith('_lantern'):
        return ('excluded', None) if p.get('hanging') == 'true' else ('solid', None)
    if b.endswith('_hanging_sign'):
        return 'excluded', None
    if solid(name):
        return 'solid', None
    # no collision: an attachment, or something MCB cannot class (floats) -> excluded
    face = p.get('face')
    if face == 'ceiling':
        return 'excluded', None
    if face == 'wall' or b.endswith(('_wall_sign', '_wall_banner', '_wall_fan')) or b in ('wall_torch', 'soul_wall_torch', 'redstone_wall_torch', 'copper_wall_torch', 'tripwire_hook'):
        f = FACING.get(p.get('facing'))
        if f is None:
            return 'excluded', None
        return 'attached', (-f[0], 0, -f[2])   # the block behind
    return 'attached', (0, -1, 0)


# ------------------------------------------------------------------ conversion
def convert(path, out, summary=False):
    h, data = read_mcbt(path)
    states = h['tables']['states']
    sx, sy, sz = h['dims']
    cause_names = h['enums']['cause']
    temp_flag = h['enums'].get('cause_temp_flag', 128)
    solid_of = [solid(s) for s in states]
    # targets: (y*sz+z)*sx+x, origin-relative
    tg = cols(h, data, 'targets')
    target = {}
    i = 0
    for s, run in zip(tg['state'], tg['run']):
        if s:
            for j in range(i, i + run):
                x, z, y = j % sx, (j // sx) % sz, j // (sx * sz)
                target[(x, y, z)] = s
        i += run
    if not target:
        raise ValueError('empty target')
    cls = {}
    for c, s in target.items():
        cls[c] = classify(states[s])
    # attached cells need a solid-class schematic support (Q-7), else excluded
    for c, (k, d) in list(cls.items()):
        if k == 'attached':
            sup = (c[0] + d[0], c[1] + d[1], c[2] + d[2])
            if cls.get(sup, ('', None))[0] != 'solid':
                cls[c] = ('excluded', None)
    xs = [c[0] for c in target]; ys = [c[1] for c in target]; zs = [c[2] for c in target]
    box = (min(xs) - 2, min(ys) - 1, min(zs) - 2, max(xs) + 2, max(ys) + 3, max(zs) + 2)

    def inbox(x, y, z):
        return box[0] <= x <= box[3] and box[1] <= y <= box[4] and box[2] <= z <= box[5]

    # initial world in the box
    bmin, bsize = h['bounds']['min'], h['bounds']['size']
    nx, ny, nz = bsize
    wi = cols(h, data, 'world_initial')
    cur = {}        # cell -> solid now (box cells only; missing = air)
    i = 0
    for s, run in zip(wi['state'], wi['run']):
        if s and solid_of[s]:
            for j in range(i, i + run):
                x, z, y = bmin[0] + j % nx, bmin[2] + (j // nx) % nz, bmin[1] + j // (nx * nz)
                if inbox(x, y, z):
                    cur[(x, y, z)] = True
        i += run
    init_state = {}
    i = 0
    for s, run in zip(wi['state'], wi['run']):
        if s:
            for j in range(i, i + run):
                x, z, y = bmin[0] + j % nx, bmin[2] + (j // nx) % nz, bmin[1] + j // (nx * nz)
                if (x, y, z) in target:
                    init_state[(x, y, z)] = s
        i += run

    lines, steps, meta = [], [], []
    stat = {'out_of_box': 0, 'excluded_events': 0, 'preplaced': 0, 'temp_by_plan': 0}
    pl = cols(h, data, 'player')
    start = None
    for k in range(len(pl['tick'])):
        start = (math.floor(pl['x'][k]), math.ceil(pl['y'][k] - 0.001), math.floor(pl['z'][k]))
        break
    if start is None:
        start = (box[0], box[1] + 1, box[2])

    def step(text, m=None):
        steps.append(text)
        if m:
            meta.append((len(steps) - 1, m))

    attached_placed = set()
    # schematic cells solid (or attached in place) at tick 0
    for c in sorted(target, key=lambda c: (c[1], c[2], c[0])):
        k, d = cls[c]
        s = init_state.get(c, 0)
        if k == 'solid' and cur.get(c):
            step(f'PUT {c[0]} {c[1]} {c[2]} SCHEM', 'kind=preplaced'); stat['preplaced'] += 1
            del cur[c]   # a shape cell is not terrain; the PUT makes it solid
        elif k == 'attached' and s and split(states[s])[0] == split(states[target[c]])[0]:
            step(f'ATTACH {c[0]} {c[1]} {c[2]} {c[0] + d[0]} {c[1] + d[1]} {c[2] + d[2]}', 'kind=preplaced'); stat['preplaced'] += 1
            attached_placed.add(c)
    terrain = sorted(cur)          # what is solid at tick 0 and is no schematic cell
    terrain_set = set(terrain)
    preput = {tuple(map(int, s.split()[1:4])) for s in steps if s.startswith('PUT')}
    for c in preput:
        cur[c] = True

    # the planner's own temporary blocks (Trace.Sink.temp -> plan rows temp_up): a block change the TraceWriter did
    # not flag (it flags only a bot click's own change within 40 ticks; a scaffolding piece that appears on top of a
    # column is an 'env' change) is still a temporary block when the planner booked one there within 40 ticks, unless
    # it is the schematic cell's own block
    plan_kinds = h['enums'].get('plan', [])
    k_up = plan_kinds.index('temp_up') if 'temp_up' in plan_kinds else -1
    booked = {}
    if k_up >= 0:
        pc = cols(h, data, 'plan')
        for i in range(len(pc['tick'])):
            if pc['kind'][i] == k_up:
                booked.setdefault((pc['x'][i], pc['y'][i], pc['z'][i]), []).append(pc['tick'][i])

    def booked_near(c, t):
        return any(abs(b - t) <= 40 for b in booked.get(c, ()))

    temps = set()
    bl = cols(h, data, 'blocks')
    nb, npl = len(bl['tick']), len(pl['tick'])
    feet = None
    pi = 0

    def player_upto(t):
        nonlocal pi, feet
        while pi < npl and pl['tick'][pi] <= t:
            if pl['flags'][pi] & 1:
                f = (math.floor(pl['x'][pi]), math.ceil(pl['y'][pi] - 0.001), math.floor(pl['z'][pi]))
                if f != feet:
                    feet = f
                    step(f'MOVE {f[0]} {f[1]} {f[2]}')
            pi += 1

    feet = start
    for r in range(nb):
        t = bl['tick'][r]
        player_upto(t - 1)
        x, y, z = bl['x'][r], bl['y'][r], bl['z'][r]
        c = (x, y, z)
        if not inbox(x, y, z):
            stat['out_of_box'] += 1
            continue
        st, cause = bl['state'][r], bl['cause'][r]
        cname = cause_names[cause & 63] if (cause & 63) < len(cause_names) else str(cause & 63)
        is_temp = bool(cause & temp_flag)
        now = solid_of[st]
        was = cur.get(c, False)
        mt = f't={t} cause={cname}'
        k, d = cls.get(c, (None, None))
        if c in temps:
            if not now:
                step(f'LIFT_DOWN {x} {y} {z}', 'kind=mcbscaf ' + mt); temps.discard(c); cur.pop(c, None)
            elif k == 'solid' and not is_temp and split(states[st])[0] == split(states[target[c]])[0]:
                step(f'LIFT_DOWN {x} {y} {z}', 'kind=mcbscaf replaced ' + mt); temps.discard(c)
                step(f'PUT {x} {y} {z} SCHEM', mt)
            continue
        is_target_block = k == 'solid' and split(states[st])[0] == split(states[target[c]])[0]
        if now and not was and (is_temp or (booked_near(c, t) and not is_target_block)):
            if not is_temp:
                stat['temp_by_plan'] += 1
            step(f'LIFT_UP {x} {y} {z}', 'kind=mcbscaf ' + mt); temps.add(c); cur[c] = True
            continue
        if k == 'excluded':
            stat['excluded_events'] += 1
            if now: cur[c] = True
            else: cur.pop(c, None)
            continue
        if k == 'attached':
            placed = st != 0 and split(states[st])[0] == split(states[target[c]])[0]
            if placed and c not in attached_placed:
                step(f'ATTACH {x} {y} {z} {x + d[0]} {y + d[1]} {z + d[2]}', mt); attached_placed.add(c)
            elif not placed and c in attached_placed:
                step(f'BREAK {x} {y} {z}', 'what=attach ' + mt); attached_placed.discard(c)
            continue
        if now and not was:
            if k == 'solid':
                step(f'PUT {x} {y} {z} SCHEM', mt if cname != 'bot_place' else f't={t}')
            else:
                step(f'PLACE {x} {y} {z}', mt)
            cur[c] = True
        elif was and not now:
            what = 'schem' if k == 'solid' else ('terrain' if c in terrain_set else 'other')
            step(f'BREAK {x} {y} {z}', f'what={what} ' + mt)
            cur.pop(c, None)
    player_upto(1 << 40)

    row = h.get('row', {})
    rowd = dict(zip(row.get('columns', []), row.get('values', [])))
    opener = gzip.open if out.endswith('.gz') else open
    with opener(out, 'wt') as f:
        f.write('B2P 1\n')
        f.write(f'# execution trace of MCB (old planner) from {path}\n')
        f.write(f"# build={rowd.get('build', '?')} seed={rowd.get('seed', '?')} env={rowd.get('env', '?')} pass={rowd.get('pass', '?')} "
                f"bot={h.get('bot', {}).get('commit', '?')[:12]} dims={sx},{sy},{sz}\n")
        f.write('box %d %d %d %d %d %d\n' % box)
        f.write('start %d %d %d\n' % start)
        for c in terrain:
            f.write('terrain %d %d %d\n' % c)
        for c in sorted(target, key=lambda c: (c[1], c[2], c[0])):
            k, d = cls[c]
            if k == 'solid':
                f.write('cell %d %d %d SCHEM\n' % c)
            elif k == 'attached':
                f.write('attach %d %d %d %d %d %d\n' % (c[0], c[1], c[2], c[0] + d[0], c[1] + d[1], c[2] + d[2]))
            else:
                f.write('excl %d %d %d\n' % c)
        mi = 0
        for i, s in enumerate(steps):
            f.write(f'step {i} {s}\n')
            while mi < len(meta) and meta[mi][0] == i:
                f.write(f'meta {i} {meta[mi][1]}\n')
                mi += 1
    if summary:
        kinds = {}
        for s in steps:
            kinds[s.split()[0]] = kinds.get(s.split()[0], 0) + 1
        n = {k: sum(1 for v in cls.values() if v[0] == k) for k in ('solid', 'attached', 'excluded')}
        print(f"{path}: cells solid={n['solid']} attached={n['attached']} excluded={n['excluded']} terrain={len(terrain)} "
              + ' '.join(f'{k}={v}' for k, v in sorted(kinds.items())) + ' ' + ' '.join(f'{k}={v}' for k, v in stat.items()))


if __name__ == '__main__':
    a = [x for x in sys.argv[1:] if not x.startswith('--')]
    if len(a) != 2:
        print(__doc__, file=sys.stderr)
        sys.exit(2)
    convert(a[0], a[1], '--summary' in sys.argv)
