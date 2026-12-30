"""python -B tools/model/convert.py [--check]  (Python 3.10+, numpy, Pillow)"""

import argparse
from copy import deepcopy
import hashlib
import io
import itertools
import json
import math
from pathlib import Path
import sys
import zipfile

import numpy as np
from PIL import Image

sys.dont_write_bytecode = True
from skills import attacks, skill, ZERO

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / 'src/main/resources/assets/endsustain'
SOURCE = Path(r'C:\Users\Administrator\Desktop\PCL\PCL\.minecraft\versions\test\config\yes_steve_model\custom\末影蘸酱0.2.1.zip')
SHA256 = 'f45123261dc554c4831f728a5ec7ab3194506e84fd51f871d6676506947b5755'
MODEL = 'geo/finale_boss.geo.json'
ANIMATION = 'animations/finale_boss.animation.json'
BLADE = 'geo/endsustain_blade.geo.json'
SWORD = 'RelicRightSword'
TEXTURE = 'textures/entity/finale/boss.png'
GLOW = 'textures/entity/finale/boss_glow.png'
EQUIPMENT = {'RelicRightSword', 'RelicRightTrident', 'RelicLeftCrossbow', 'RelicRightCrossbow', 'RelicMantle'}
CORNERS = np.array(list(itertools.product([0, 1], repeat=3)))


def require(condition, message):
    if not condition:
        raise ValueError(message)


def load():
    data = SOURCE.read_bytes()
    require(hashlib.sha256(data).hexdigest() == SHA256, 'Unexpected ZIP SHA-256')
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        metadata = json.loads(z.read('ysm.json'))['metadata']
        geometry = json.loads(z.read('main.json'))
        main = json.loads(z.read('animations/main.animation.json'))['animations']
        image = Image.open(io.BytesIO(z.read('textures/default.png'))).convert('RGBA')
    geometry['_source'] = {'archive': SOURCE.name, 'sha256': SHA256, 'metadata': metadata}
    return geometry, main, image


def filter_rig(model, main):
    original = model['bones']
    require(len(original) == 223 and sum(len(b.get('cubes', [])) for b in original) == 1703, 'Wrong source rig')
    # parallel3 has separate switches on torso, cuffs, shoes, all skirt panels and hair.
    wardrobe = set(main['parallel3']['bones'])
    require(wardrobe == {b['name'] for b in original if b['name'].startswith(('EAC', 'EAH'))}, 'Unknown outfit switch')
    unused = {name for name in wardrobe if not name.startswith(('EAC0_', 'EAH0_'))}
    require(EQUIPMENT <= set(main['parallel2']['bones']), 'Unknown equipment')
    unused.update(('AsterLeft', 'AsterRight', 'RelicLeftSword', 'RelicLeftTrident', 'molang',
                   'VanillaRightBowMask', 'VanillaLeftBowMask'))
    bones = {}
    for bone in original:
        name = bone['name']
        if name in unused or bone.get('parent') in unused or name.endswith('Locator'):
            unused.add(name)
            continue
        require(name not in bones and (name == 'Root' or bone['parent'] in bones), name)
        if name.endswith('Shape') and bone.get('parent') in EQUIPMENT - {'RelicMantle'}:
            # Remove player-specific draw angles, keep the palm pivot. Bank the two
            # crossbows oppositely so their 20-pixel limbs cannot overlap on aim.
            bone['rotation'] = [0, (53 if 'Right' in name else -53) if 'Crossbow' in name else 0, 0]
        bones[name] = bone
    for name, hand in [('PigGrip', 'RightHand'), ('PigSheath', 'LeftHand')]:
        bones[name] = {'name': name, 'parent': hand, 'pivot': list(bones[hand]['pivot'])}
    # Belt socket in torso space: level with the waist, outside the left skirt panel.
    bones['PigBelt'] = {'name': 'PigBelt', 'parent': 'UpBody', 'pivot': [4.65, 16.45, -1.9],
                        'rotation': [-121, 18, 0]}
    model['bones'] = list(bones.values())
    model['description']['identifier'] = 'geometry.endsustain.finale_boss'
    return bones


def atlas(bones, image):
    # Some glow UVs also paint ordinary surfaces. Give only ysmGlow faces an
    # isolated strip in unused atlas space so an additive pass cannot light skin.
    require(image.size == (512, 512), 'Wrong texture')
    mask = Image.new('RGBA', image.size)
    tiles = {}
    x, y = 0, 480
    for name, bone in bones.items():
        for cube in bone.get('cubes', []):
            for face in cube['uv'].values():
                u, v, w, h = map(int, face['uv'] + face['uv_size'])
                require(0 <= u < u+w <= 512 and 0 <= v < v+h <= y, (name, face))
                if not name.startswith('ysmGlow_'):
                    continue
                tile = (u, v, u+w, v+h)
                if tile not in tiles:
                    require(x+w <= 512 and y+h <= 512, 'Glow atlas overflow')
                    mask.paste(image.crop(tile), (x, y))
                    tiles[tile] = [x, y]
                    x += w + 1
                face['uv'] = tiles[tile]
    require(mask.getbbox() is not None and image.crop((0, y, 512, 512)).getbbox() is None, 'Glow mask collision')
    image.paste(mask.crop((0, y, 512, 512)), (0, y))
    return mask


def rotation(angles):
    # GeckoLib applies Z/Y/X and mirrors X. Compute directly in input model space.
    x, y, z = np.radians(angles) * [-1, 1, -1]
    a, b, c = np.cos([x, y, z]); i, j, k = np.sin([x, y, z])
    return np.array([[b*c, i*j*c-a*k, a*j*c+i*k], [b*k, i*j*k+a*c, a*j*k-i*c], [-j, i*b, a*b]])


def transform(bone, pose):
    pivot = np.array(bone['pivot'])
    rot = rotation(np.add(bone.get('rotation', ZERO), pose.get('rotation', ZERO)))
    matrix = np.eye(4)
    matrix[:3, :3] = rot * pose.get('scale', 1)
    matrix[:3, 3] = pivot + pose.get('position', ZERO) - matrix[:3, :3] @ pivot
    return matrix


def mesh(bones):
    result = {}
    for name, bone in bones.items():
        if not bone.get('cubes'):
            continue
        pieces = []
        for cube in bone['cubes']:
            points = cube['origin'] + CORNERS * cube['size']
            pieces.append((points-cube['pivot']) @ rotation(cube.get('rotation', ZERO)).T + cube['pivot'])
        result[name] = np.vstack(pieces)
    return result


def bone_matrices(bones, poses, equipment=()):
    matrices = {None: np.eye(4)}
    for name, bone in bones.items():
        parent = bone.get('parent')
        if parent not in matrices or (name in EQUIPMENT and name not in equipment):
            continue
        matrices[name] = matrices[parent] @ transform(bone, poses.get(name, {}))
    return matrices


def bounds(bones, points, poses, equipment=()):
    matrices = bone_matrices(bones, poses, equipment)
    vertices = np.vstack([v @ matrices[n][:3, :3].T + matrices[n][:3, 3]
                          for n, v in points.items() if n in matrices])
    return vertices.min(axis=0), vertices.max(axis=0)


def blade_assets(geometry, bones, image):
    # Separate bake so the boss renderer cannot hide/animate the item. Extract
    # AFTER atlas() so every face, including Gleam, uses the boss UV and mask.
    grip = np.array(bones[SWORD]['pivot'])
    blade = {}
    for name, original in bones.items():
        if name != SWORD and original.get('parent') not in blade:
            continue
        bone = blade[name] = deepcopy(original)
        if name == SWORD:
            del bone['parent']
        for part in (bone, *bone.get('cubes', [])):
            for key in ('pivot', 'origin'):
                if key in part:
                    part[key] = (part[key] - grip).round(8).tolist()
    require({n: len(b.get('cubes', [])) for n, b in blade.items()} ==
            {SWORD: 0, SWORD+'Shape': 26, 'ysmGlow_'+SWORD+'Gleam': 5}, 'Incomplete blade subtree')
    points = mesh(blade)
    source = mesh({n: bones[n] for n in blade})
    for n, vertices in points.items():
        require(np.allclose(vertices + grip, source[n], atol=1e-7, rtol=0), 'Blade drift: ' + n)
        require(all(a['uv'] == b['uv'] for a, b in zip(blade[n]['cubes'], bones[n]['cubes'])), 'Blade UV: ' + n)
    lo, hi = bounds(blade, points, {}, {SWORD})
    require(np.allclose((lo+hi)[[0, 2]], 0) and np.allclose([lo[1], hi[1]], [-4.62, 19.335]), 'Blade axis')
    description = {**geometry['minecraft:geometry'][0]['description'], 'identifier': 'geometry.endsustain.blade',
                   'visible_bounds_width': 2, 'visible_bounds_height': 2, 'visible_bounds_offset': [0, .46, 0]}
    model = {**geometry, 'minecraft:geometry': [{'description': description, 'bones': list(blade.values())}]}

    # Only the particle sprite belongs on the block atlas. Sample the blade's long face.
    edge = max(blade[SWORD+'Shape']['cubes'], key=lambda c: c['size'][1])['uv']['north']
    u, v = edge['uv']; w, h = edge['uv_size']
    particle = image.crop((u, v, u+w, v+h)).resize((16, 16), Image.Resampling.NEAREST)
    require(particle.getbbox() is not None, 'Empty blade particle')
    item = json.loads((ASSETS / 'models/item/endsustain_blade.json').read_bytes())
    require(item['parent'] == 'minecraft:builtin/entity' and
            item['textures'] == {'particle': 'endsustain:item/endsustain_blade_particle'}, 'Legacy flat blade model')
    # ItemTransform applies T * Rx * Ry * Rz * S in mirrored-X model pixels.
    vertices = np.vstack(list(points.values())) * [-1, 1, 1]
    for view in ('gui', 'fixed', 'ground'):
        display = item['display'][view]
        x, y, z = display['rotation']
        projected = (vertices * display['scale']) @ rotation((x, -y, z)) + display['translation']
        low, high = projected.min(0), projected.max(0)
        require(np.max(np.abs(projected)) < 8 and abs(low[0]+high[0]) < .01, 'Blade clipping: ' + view)
        if view != 'ground':
            require(abs(low[1]+high[1]) < .01 and high[1] > 6, 'Blade framing: ' + view)
    for view in ('firstperson', 'thirdperson'):
        # Vanilla mirrors X translation and Y/Z rotation for the left hand.
        require(item['display'][view+'_righthand'] == item['display'][view+'_lefthand'], 'Blade hand mismatch')
    return {BLADE: encode(model), 'textures/item/endsustain_blade_particle.png': png(particle),
            'animations/endsustain_blade.animation.json': encode({'format_version': '1.8.0', 'animations': {}})}


def numeric_channels(original):
    # Keep the source's numeric samples, removing YSM's Catmull-Rom envelopes.
    # GeckoLib receives only linear numeric vectors, no assignments or query strings.
    def vector(key):
        if isinstance(key, dict):
            key = key['post']
        return key if isinstance(key, list) else [key]*3
    return {channel: ({time: vector(v) for time, v in value.items()} if isinstance(value, dict) else vector(value))
            for channel, value in original.items()}


def sample(channel, time):
    if not isinstance(channel, dict):
        return channel
    entries = list(channel.items())
    prev, start = entries[0]
    for end, value in entries[1:]:
        if time <= float(end):
            p = (time - float(prev)) / (float(end) - float(prev))
            return [a+(b-a)*p for a, b in zip(start, value)]
        prev, start = end, value
    return start


def sample_pose(tracks, time):
    return {name: {k: sample(v, time) for k, v in channels.items()} for name, channels in tracks.items()}


def gait(main, bones, points):
    result = {}
    for key in ('idle', 'walk', 'run', 'sleep'):
        source = main[key]
        tracks = {n: numeric_channels(v) for n, v in source['bones'].items()
                  if n != 'molang' and not n.endswith(('Eyelid', 'Eyebrow'))}
        if key in ('run', 'walk'):
            tracks['Root']['rotation'] = [0, 0, 0]  # do not bank the feet with ysm.head_yaw
            positions = tracks['Root']['position']
            for time, value in positions.items():
                minimum, _ = bounds(bones, points, sample_pose(tracks, float(time)))
                # Preserve the run's short airborne phase, plant the support foot.
                value[1] = round(value[1] - minimum[1] + (min(.85, max(0, minimum[1])) if key == 'run' else 0), 5)
            if key == 'walk':
                tracks.update({'FrontSkirt': {'rotation': [-6, 0, 0]}, 'BackSkirt': {'rotation': [6, 0, 0]}})
            tracks['FLongHair'] = {'rotation': [12 if key == 'run' else 5, 0, 0]}
        if key == 'sleep':
            # YSM normally supplies the bed transform outside the animation. Rotate
            # the whole curled pose onto its side here, without setting MC bed pose.
            tracks['MAllBody'] = tracks.pop('Root')
            tracks['Root'] = {'rotation': [-90, 0, 0], 'position': [0, 0, 0]}
            lo, hi = bounds(bones, points, tracks)
            offset = -(lo + hi) / 2
            offset[1] = -lo[1]
            tracks['Root']['position'] = offset.round(5).tolist()
        result[key] = (source.get('animation_length', 3.0), tracks)

    # Wake is a grounded 10-tick unroll, not a reset of head/eyes after rendering.
    sleep = result['sleep'][1]
    wake = {}
    for tick in range(11):
        weight = .5 + .5 * math.cos(math.pi*tick/10)
        pose = {n: {ch: [round(x*weight, 5) for x in values] for ch, values in t.items() if ch != 'scale'}
                for n, t in sleep.items()}
        lo, _ = bounds(bones, points, pose)
        pos = pose['Root']['position']
        pos[1] = round(pos[1] - lo[1], 5)
        for name, data in pose.items():
            for ch, vec in data.items():
                wake.setdefault(name, {}).setdefault(ch, {})[str(tick/20)] = vec
    result['wake'] = (.5, wake)
    return result


def blade_sockets(bones, frames, tracks):
    # Bake the inverse arm chain into the grip, not the hand or the sleeve. Unwrap both
    # solutions of ZYX about the previous key to avoid a 360-degree wrist flip.
    for socket in ('PigGrip', 'PigSheath'):
        keys = tracks[socket] = {'rotation': {}, 'scale': {}}
        previous = np.zeros(3)
        for tick, *_, edge, look, size in frames:
            time = tick / 20
            pose = sample_pose(tracks_without_sockets(tracks), time)
            m = bone_matrices(bones, pose)
            hand = bones[socket]['parent']
            pitch, yaw = edge if socket == 'PigGrip' else (239, 54)
            r = m[hand][:3, :3].T @ m['UpBody'][:3, :3] @ rotation((pitch, yaw, 0))
            x, y, z = np.degrees([math.atan2(r[2, 1], r[2, 2]), math.asin(np.clip(-r[2, 0], -1, 1)),
                                  math.atan2(r[1, 0], r[0, 0])])
            choices = np.array([[-x, y, -z], [-x+180, 180-y, -z+180]])
            choices += 360 * np.round((previous-choices)/360)
            previous = min(choices, key=lambda a: np.linalg.norm(a-previous))
            require(np.allclose(rotation(previous), r), 'Socket rotation')
            keys['rotation'][str(time)] = previous.round(5).tolist()
            keys['scale'][str(time)] = [size]*3

    # When the left hand closes on the scabbard, bring the whole seated weapon
    # to the same transform. Keep the belt motion independent of the idle arm swing.
    end = frames[-1][0]
    m = bone_matrices(bones, sample_pose(tracks, 7/20))
    seat = np.linalg.solve(m['UpBody'], m['PigSheath'] @ [*bones['PigSheath']['pivot'], 1])
    belt = bones['PigBelt']
    offset = (seat[:3] - belt['pivot']).round(6).tolist()
    turn = np.subtract([-121, 54, 0], belt['rotation']).tolist()
    tracks['PigBelt'] = {
        channel: {str(t / 20): list(value) for t, value in
                  [(0, ZERO), (3, ZERO), (7, aligned), (end-5, aligned), (end, ZERO)]}
        for channel, aligned in [('position', offset), ('rotation', turn)]
    }


def tracks_without_sockets(tracks):
    return {k: v for k, v in tracks.items() if k not in ('PigGrip', 'PigSheath')}


def clips(main, bones):
    points = mesh(bones)
    lower = {'Root', 'MAllBody', 'AllBody', 'DownBody'}
    for name, bone in bones.items():
        if bone.get('parent') in lower and name != 'UpBody':
            lower.add(name)
    output = {}
    for name, (duration, tracks) in gait(main, bones, points).items():
        for part in ('legs', 'body'):
            keyed = {n: t for n, t in tracks.items() if (n in lower) == (part == 'legs')}
            output[part + '.' + name] = {'loop': name != 'wake', 'animation_length': duration, 'bones': keyed}
    blink = main['pre_parallel1']
    eyes = {}
    for name, data in blink['bones'].items():
        eyes[name] = {}
        for channel, frames in numeric_channels(data).items():
            # Shift closure away from spawn. Avoid singular normals on flattened lids.
            keys = {'0.0': frames['0.0']}
            for time, value in frames.items():
                keys[str(round(3.5 + float(time), 4))] = [max(.01, v) for v in value] if channel == 'scale' else value
            keys['4.0'] = keys['0.0']
            eyes[name][channel] = keys
    output['blink'] = {'loop': True, 'animation_length': blink['animation_length'], 'bones': eyes}
    closed = {n: numeric_channels(v) for n, v in main['sleep']['bones'].items() if n.endswith('Eyebrow')}
    for side in ('Left', 'Right'):
        closed[side+'Eyelid'] = {'scale': [1, .01, 1]}
    output['closed'] = {'loop': True, 'animation_length': 1, 'bones': closed}
    for name, frames in attacks():
        output[name] = skill(name, frames)
        if name in ('pig_draw', 'pig_pierce'):
            blade_sockets(bones, frames, output[name]['bones'])
        require(lower.isdisjoint(output[name]['bones']), 'Attack masks gait: ' + name)
    # Each controller owns a disjoint set of channels; explicitly key its rest
    # values too, so no old weapon, sleep transform or brow survives a switch.
    for group in ([n for n in output if n.startswith('legs.')],
                  [n for n in output if n not in ('blink', 'closed') and not n.startswith('legs.')]):
        channels = sorted({(b, k) for n in group for b, t in output[n]['bones'].items() for k in t})
        for name in group:
            tracks = output[name]['bones']
            for bone, ch in channels:
                tracks.setdefault(bone, {}).setdefault(ch, [1 if ch == 'scale' else 0]*3)
    return output


def validate_casts(bones, animations):
    def frame(name, tick):
        return bone_matrices(bones, sample_pose(animations[name]['bones'], tick/20), EQUIPMENT)

    def pivot(matrices, name):
        return (matrices[name] @ [*bones[name]['pivot'], 1])[:3]

    def offset(point):
        # Facing +Z: Gecko mirrors X, then FinaleRenderer turns 180 degrees.
        # GeoEntityRenderer adds .01 block before the boss's uniform scale.
        return ((point + [0, .16, 0]) * [-1, 1, -1] * (1.8/36.5)).round(5)

    for name, ticks in [('blade_throw', 44), ('healing_barrage', 64), ('curtain', 80)]:
        clip = animations[name]
        require(not clip['loop'] and clip['animation_length'] == ticks/20, name + ': duration')
    forward = [0, 0, -1]
    for name, end, releases in [('pig_draw', 50, (14, 25)), ('pig_pierce', 60, (34,))]:
        require(animations[name]['animation_length'] == end / 20, name + ': duration')
        for tick in np.arange(0, end + .25, .25):
            m = frame(name, tick)
            if tick in (0, end):
                require(np.allclose(np.linalg.solve(m['UpBody'], m['PigBelt']), transform(bones['PigBelt'], {})),
                        (name, tick, 'belt not at rest'))
            if 7 <= tick <= 8 or end-9 <= tick <= end-8:
                require(np.allclose(pivot(m, 'PigBelt'), pivot(m, 'PigSheath'), atol=.001) and
                        np.allclose(m['PigBelt'][:3, :3], m['PigSheath'][:3, :3], atol=.001),
                        (name, tick, 'belt handoff'))
            for socket, hand in [('PigGrip', 'RightHand'), ('PigSheath', 'LeftHand')]:
                require(np.allclose(pivot(m, socket), pivot(m, hand)), (name, tick, 'palm separation'))
            if tick in (7, 8, end-9, end-8):
                seated = pivot(m, 'LeftHand') - m['PigSheath'][:3, 1] * (56 * .00445 * 16)
                error = np.linalg.norm(seated-pivot(m, 'RightHand'))
                require(error < .15 and np.allclose(m['PigGrip'][:3, 1], m['PigSheath'][:3, 1], atol=.001),
                        (name, tick, 'scabbard handoff', error))
            if tick in releases:
                require(np.allclose(m['PigGrip'][:3, 1], forward, atol=.001), (name, tick, 'off-axis'))
                print(name, tick, 'grip', offset(pivot(m, 'RightHand')), 'tip forward')
    windup, release = frame('blade_throw', 19), frame('blade_throw', 24)
    require(pivot(windup, SWORD)[1] > 32 and pivot(windup, SWORD)[2] > 0, 'Missing overhead windup')
    for tick in np.arange(0, 24, .25):
        axis = frame('blade_throw', tick)[SWORD+'Shape'][:3, 1]
        require(np.dot(axis, forward) > .7 * np.linalg.norm(axis), ('Blade points away', tick))
    require(np.allclose(release[SWORD+'Shape'][:3, 1], forward) and pivot(release, SWORD)[2] < -10,
            'Blade must leave the hand at full size, tip forward')
    print('blade_throw @24 (right/up/forward): hand', offset(pivot(release, 'RightHand')),
          'grip', offset(pivot(release, SWORD)))

    bow = 'RelicRightCrossbow'
    bolt = bow + 'Starfall'
    require(not any(isinstance(v, dict) for n, track in animations['healing_barrage']['bones'].items()
                    if 'RelicLeftCrossbow' in n for v in track.values()), 'Offhand bow animated')
    require(bones[bow]['parent'] == 'RightHand' and len(bones[bow+'Shape']['cubes']) == 40,
            '0.2.1 custom handheld crossbow missing')
    for tick in range(12, 51, 2):
        aim, kick = frame('healing_barrage', tick), frame('healing_barrage', tick+1)
        require(np.allclose(offset(pivot(aim, bolt)), [.20342, 1.18278, .63494]), ('Muzzle drift', tick))
        require(all(np.allclose(aim[n][:3, 1], forward) for n in (bow+'Shape', bolt)), ('Off-axis shot', tick))
        require(pivot(kick, bow)[2] > pivot(aim, bow)[2] + 1 and kick[bolt][1, 1] > .1, ('Missing recoil', tick))
    require(np.linalg.norm(frame('healing_barrage', 52)[bow][:3, 1]) > .99 and
            np.linalg.norm(frame('healing_barrage', 58)[bow][:3, 1]) < .05, 'Crossbow recovery')
    prayer = frame('curtain', 26)
    require(np.linalg.norm(pivot(prayer, 'LeftHand') - pivot(prayer, 'RightHand')) < 4 and
            pivot(frame('curtain', 40), 'RightHand')[1] > 30, 'Prayer or starfall missing')
    for tick in range(56, 81):
        bow_pose = frame('curtain', tick)
        require(bow_pose['UpBody'][1, 1] > math.cos(math.radians(32)) and
                bow_pose['Head'][1, 1] > math.cos(math.radians(45)), ('Excessive bow', tick))
    require(24 < pivot(frame('curtain', 80), 'Head')[1] < 26, 'Missing farewell bow')


def validate(bones, animations, image, mask):
    require(sum(n.startswith(('EAC0_', 'EAH0_')) for n in bones) == 19, 'Missing default outfit or pin')
    require(all(not n.startswith(('EAC1', 'EAC2', 'EAC3', 'EAH1', 'EAH2', 'EAH3', 'Aster', 'ysmGlow_Aster',
                                  'RelicLeftTrident', 'RelicLeftSword')) for n in bones), 'Spare branch leaked')
    for name, bone in bones.items():
        for cube in bone.get('cubes', []):
            for face in cube['uv'].values():
                u, v = face['uv']; w, h = face['uv_size']
                require(0 <= u < u+w <= 512 and 0 <= v < v+h <= 512, 'UV outside atlas')
                require((v >= 480) == name.startswith('ysmGlow_'), 'Emissive leak: ' + name)
    require(image.size == mask.size == (512, 512), 'Atlas mismatch')
    for name, clip in animations.items():
        for bone, channels in clip['bones'].items():
            require(bone in bones, name + ':' + bone)
            for channel, data in channels.items():
                require(channel in ('position', 'scale', 'rotation'), channel)
                if isinstance(data, dict):
                    keys = list(map(float, data))
                    require(keys == sorted(set(keys)) and keys[0] == 0 and keys[-1] <= clip['animation_length'], (name, bone, keys))
                for vec in data.values() if isinstance(data, dict) else [data]:
                    require(len(vec) == 3 and all(math.isfinite(x) for x in vec), (name, bone, vec))
                    require(channel != 'scale' or min(vec) > 0, 'Singular scale')
    for name, ticks in {'crescent': [14, 26], 'volley': [20, 32], 'impale': [24, 34, 44],
                        'corridor': [30, 50], 'return': [20, 28, 40, 48], 'eclipse': [40, 62, 102],
                        'phase': [20], 'curtain': [26, 40, 80], 'blade_throw': [19, 23, 24, 44],
                        'prelude': [60], 'cleave_pass': [16, 20, 22, 32, 40],
                        'healing_barrage': [*range(12, 53), 58, 64]}.items():
        frames = animations[name]['bones']['UpBody']['rotation']
        require(all(str(t/20) in frames for t in ticks), name + ': missing event frame')
    validate_casts(bones, animations)
    legs = set(animations['legs.idle']['bones'])
    body = set(animations['body.idle']['bones'])
    eyes = set(animations['blink']['bones'])
    require(legs.isdisjoint(body) and eyes.isdisjoint(legs | body), 'Overlapping controllers')
    for name, clip in animations.items():
        expected = eyes if name in ('blink', 'closed') else legs if name.startswith('legs.') else body
        require(set(clip['bones']) == expected, name + ': stale channels')
    for side in ('Left', 'Right'):
        lid = side + 'Eyelid'
        require(bones[side + 'EyesBase']['parent'] == lid, 'Pupils outside eyelid')
        require(animations['closed']['bones'][lid]['scale'][1] == .01, 'Sleep eyelid')
        blink = animations['blink']['bones'][lid]['scale']
        require([sample(blink, t)[1] for t in (0, 3.6, 4)] == [1, .01, 1], 'Blink envelope')
    points = mesh(bones)
    for name, tick, part in (('crescent', 14, 'RelicRightSwordShape'), ('crescent', 26, 'RelicRightSwordShape'),
                             ('volley', 20, 'RelicRightCrossbowStarfall'), ('volley', 32, 'RelicLeftCrossbowStarfall'),
                             ('impale', 24, 'RelicRightTridentShape'), ('impale', 34, 'RelicRightTridentShape'),
                             ('impale', 44, 'RelicRightTridentShape')):
        pose = sample_pose(animations[name]['bones'], tick/20)
        lo, hi = bounds(bones, {part: points[part]}, pose, EQUIPMENT)
        require(hi[2] < 0 and (abs(lo[1]) < .5 if name == 'impale' else lo[2] < -24), (name, tick, part))
    for name in ('idle', 'walk', 'run', 'sleep', 'wake'):
        base = animations['legs.'+name]
        tracks = base['bones'] | animations['body.'+name]['bones']
        samples = [bounds(bones, points, sample_pose(tracks, t)) for t in np.linspace(0, base['animation_length'], 41)]
        low = min(v[0][1] for v in samples)
        high = max(v[1][1] for v in samples)
        print(f'{name}: y={low:.3f}..{high:.3f} model pixels')
        require(low >= -.45 and (name != 'idle' or abs(high - 36.5) < .3), name + ': bounds')
    print(f'{len(bones)} bones, {sum(len(b.get("cubes", [])) for b in bones.values())} cubes, {len(animations)} clips')


def png(image):
    buf = io.BytesIO()
    image.save(buf, format='PNG', compress_level=9)
    return buf.getvalue()


def encode(data):
    return (json.dumps(data, ensure_ascii=False, allow_nan=False, separators=(',', ':')) + '\n').encode('utf-8')


def validate_guide(bones, clips):
    layers = ('flight.float', 'body.idle', 'legs.idle', 'left.idle', 'blink')
    used = set()
    for key in layers:
        clip = clips[key]
        names = set(clip['bones'])
        require(clip['loop'] and names <= bones.keys() and not names & used, key + ': overlapping or missing bones')
        used.update(names)
        for track in clip['bones'].values():
            for channel in track.values():
                require(sample(channel, 0) == sample(channel, clip['animation_length']), key + ': loop seam')
    flight = clips['flight.float']['bones']['MAllBody']['position']
    y = [v[1] for v in flight.values()]
    require(.06 <= (max(y)-min(y)) * .48 / 36.5 <= .08, 'Check visible companion bob')
    wave = clips['action.wave']
    require(wave['animation_length'] == 1.5 and not wave.get('loop'), 'Wave must last 30 ticks')
    require(set(wave['bones']) == set(clips['left.idle']['bones']) == {'LeftArm', 'LeftForeArm', 'UpperBody'},
            'Wave should only replace the left arm and torso lean')
    points = mesh(bones)
    for phase in np.arange(0, 1.8, .15):
        xs = []
        for t in (.35, .55, .75, .95, 1.15):
            pose = sample_pose(clips['body.idle']['bones'], (t+phase) % 1.8) | sample_pose(wave['bones'], t)
            matrices = bone_matrices(bones, pose)
            hand = matrices['LeftHand'] @ [*bones['LeftHand']['pivot'], 1]
            hair = matrices['Hair']
            crown = (points['Hair'] @ hair[:3, :3].T + hair[:3, 3])[:, 1].max()
            require(hand[1] > crown, ('Left hand below crown', phase, t, hand[1], crown))
            xs.append(hand[0])
        require(min(xs[::2]) - max(xs[1::2]) > 2.5, 'Wave should swing twice above the head')


def generate():
    geometry, main, image = load()
    bones = filter_rig(geometry['minecraft:geometry'][0], main)
    mask = atlas(bones, image)
    animations = clips(main, bones)
    validate(bones, animations, image, mask)
    blade = blade_assets(geometry, bones, image)
    # The guide needs its own baked rig: no combat equipment or shared hide/pose flags.
    guide = json.loads(encode(geometry))
    geo = guide['minecraft:geometry'][0]
    geo['description']['identifier'] = 'geometry.endsustain.guide'
    excluded = EQUIPMENT | {'PigGrip', 'PigSheath', 'PigBelt'}
    kept = {}
    for bone in geo['bones']:
        name = bone['name']
        if name in excluded or bone.get('parent') in excluded:
            excluded.add(name)
        else:
            kept[name] = bone
    geo['bones'] = list(kept.values())
    lo, hi = bounds(kept, mesh(kept), {})
    require(abs(lo[0]+hi[0])<.01 and abs(hi[1]+lo[1]-36.5)<.01, 'Check guide GUI center')
    # The companion has hand-authored clips. Check them against the exported rig;
    # regenerating the boss must not replace the guide's wave/hover with boss idle.
    validate_guide(kept, json.loads((ASSETS / 'animations/guide.animation.json').read_bytes())['animations'])
    return {MODEL: encode(geometry), ANIMATION: encode({'format_version': '1.8.0', 'animations': animations}),
            'geo/guide.geo.json': encode(guide),
            TEXTURE: png(image), GLOW: png(mask), **blade}


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true', help='compare without writing')
    args = parser.parse_args()
    for name, data in generate().items():
        path = ASSETS / name
        if not args.check:
            path.write_bytes(data)
        require(path.read_bytes() == data, 'Generated asset mismatch: ' + name)
        print(hashlib.sha256(data).hexdigest(), name)


if __name__ == '__main__':
    run()
