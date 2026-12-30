"""Boss poses in Bedrock degrees. Frame numbers are server ticks (20 Hz)."""

ZERO = (0, 0, 0)


def poses(frames):
    # torso (pitch, yaw, bank), right/left (lift, yaw, outward roll, elbow),
    # weapon pitch from vertical / wing opening, head pitch, equipment materialisation.
    for tick, torso, right, left, prop, look, size in frames:
        pose = {
            'UpBody': {'rotation': torso},
            'Head': {'rotation': (look - torso[0], -torso[1] * .8, -torso[2] * .6)},
            'LongHair': {'rotation': (max(0, torso[0] * .65 - look), 0, -torso[2] * .4)},
        }
        for side, sign, arm in [('Right', 1, right), ('Left', -1, left)]:
            lift, yaw, roll, bend = arm
            # The two resting upper arms already have ±18 degrees of roll.
            pose[side + 'Arm'] = {'rotation': (-lift, yaw, (roll - 18) * sign)}
            pose[side + 'ForeArm'] = {'rotation': (-bend, 0, 0)}
        yield tick, pose, prop, size


# Neither leg nor the gait root is keyed in these clips. Equipment rotates around
# its original palm pivot, not a player item locator or a displaced forearm.
def skill(name, frames):
    tracks = {}
    weapon = {'crescent': 'Sword', 'blade_throw': 'Sword', 'cleave_pass': 'Sword', 'volley': 'Crossbow',
              'healing_barrage': 'Crossbow', 'impale': 'Trident'}.get(name)
    for tick, pose, prop, size in poses(frames):
        if weapon:
            for side in ('Right', 'Left') if name == 'volley' else ('Right',):
                grip = 'Relic' + side + weapon
                # Cancel elevation of the arm chain, keeping its yaw. +Y is the
                # long axis of all three source meshes, -Z is straight ahead.
                angle = prop - sum(pose[n]['rotation'][0] for n in ('UpBody', side+'Arm', side+'ForeArm'))
                pose[grip] = {'rotation': (angle, 0, 0), 'scale': (size,)*3}
                if weapon == 'Crossbow':
                    corona = 'ysmGlow_' + grip + 'Corona'
                    pose[corona] = {'rotation': (0, 0, 2.3 * tick * (1 if side == 'Right' else -1))}
        if name == 'healing_barrage':
            # Unbank the single bow and straighten its nocked bolt. Keep the
            # original dual-bow cant and Starfall tilt for volley.
            pose['RelicRightCrossbowShape'] = {'rotation': (0, -53, 0)}
            pose['RelicRightCrossbowStarfall'] = {'rotation': (-4.8, 0, 0)}
        if name in ('return', 'eclipse'):
            pose['RelicMantle'] = {'scale': (size,)*3}
            for side, sign in [('Right', 1), ('Left', -1)]:
                wing = 'Relic' + side + 'Wing'
                pose[wing] = {'rotation': (prop * .23, sign * (38 - prop * .35), sign * prop)}
                pose[wing + 'Train'] = {'rotation': (prop * .12, 0, -sign * prop * .22)}
        for bone, channels in pose.items():
            for channel, vec in channels.items():
                tracks.setdefault(bone, {}).setdefault(channel, {})[str(tick / 20)] = list(vec)
    return {'loop': False, 'animation_length': tick / 20, 'bones': tracks}


RELAX = (0, 0, 18, 0)
REST = (ZERO, RELAX, RELAX, 90, 0, .02)


def blade_frames(sa):
    # Pitch/yaw pairs describe the blade in torso space; curve the draw out of the
    # scabbard before turning the edge. The two hands meet at both handoffs.
    seat = ((9, -19, 3), (28.7, -29.8, -19.4, .3), (0, 8, -2, 22), (239, 54), 8, 1)
    rest = (ZERO, RELAX, RELAX, (239, 54), 0, 1)
    frames = [(0, *rest), (4, (5, -12, 2), (18, -24, 0, 20), (0, 8, 3, 20), (239, 54), 5, 1),
              (7, *seat), (8, *seat),
              (10, (11, -12, 3), (40, -15, -8, 15), (-8, 4, 6, 14), (229, 46), 4, 1)]
    if sa:
        frames += [
            (14, (7, 14, 4), (59, 26, 14, 32), (-11, 0, 12, 24), (155, 41), 0, 1),
            (20, (0, 29, 6), (77, 44, 12, 57), (-10, -5, 8, 30), (73, 38), -6, 1),
            (28, (-7, 41, 8), (96, 50, 11, 60), (-8, -2, 9, 28), (28, 24), -9, 1),
            (32, (-8, 39, 9), (108, 48, 14, 52), (-6, -6, 9, 25), (32, 25), -5, 1),
            (34, (13, 0, 0), (95, 0, 0, 8), (-18, 0, 26, 25), (77, 0), 5, 1),
            (36, (18, -9, -3), (77, -13, 5, 9), (-21, 0, 33, 16), (89, -15), 11, 1),
            (41, (12, -6, -2), (71, -5, 8, 12), (-13, 0, 22, 18), (101, -7), 4, 1)]
    else:
        frames += [
            (12, (6, 17, 5), (65, 39, 8, 23), (-13, 4, 17, 12), (146, 52), 0, 1),
            (14, (10, 0, 0), (92, 0, 0, 8), (-15, 0, 27, 13), (80, 0), 4, 1),
            (17, (13, -31, -5), (83, -34, 7, 12), (-12, 0, 22, 17), (68, -50), 6, 1),
            (22, (6, -38, -6), (78, -41, 3, 29), (-4, -9, 12, 26), (47, -45), 0, 1),
            (25, (12, 0, 0), (93, 0, 0, 9), (-12, 0, 26, 21), (78, 0), 5, 1),
            (28, (10, 32, 6), (66, 46, 20, 23), (-11, 0, 18, 23), (113, 41), 6, 1)]
    end = 60 if sa else 50
    return frames + [
        (end-16, (5, 8, 2), (43, 25, 13, 30), (0, 9, 3, 29), (155, 30), 4, 1),
        (end-12, (9, -5, 3), (41, -6, 1, 13), (-6, 9, 4, 18), (220, 42), 10, 1),
        (end-9, *seat), (end-8, *seat), (end-5, *seat), (end, *rest)]


def attacks():
    yield 'pig_draw', blade_frames(False)
    yield 'pig_pierce', blade_frames(True)
    yield 'crescent', [
        (0, *REST),
        (6, (0, 26, 5), (54, 40, 0, 23), (20, 30, 20, 48), 40, -4, 1),
        (11, (-5, 43, 8), (78, 47, 0, 17), (25, 45, 10, 70), 58, 2, 1),
        (14, (8, 0, -3), (83, 0, 0, 10), (-12, 0, 36, 15), 90, 5, 1),
        (17, (12, -43, -8), (81, -43, 0, 21), (-16, -30, 48, 8), 106, 6, 1),
        (23, (8, -46, -5), (73, -45, 0, 32), (0, -20, 32, 20), 83, 0, 1),
        (26, (11, 0, 4), (85, 0, 0, 11), (35, 10, 23, 30), 94, 7, 1),
        (29, (9, 42, 8), (71, 48, 0, 17), (36, 39, 18, 58), 101, 8, 1),
        (34, (4, 20, 3), (36, 30, 0, 22), (18, 21, 18, 25), 107, 6, 1),
        (38, *REST),
    ]
    yield 'prelude', [
        (0, *REST), (12, (4, 0, 0), (34, -17, 6, 69), (34, 17, 6, 69), 0, 8, 1),
        (34, (7, 0, 0), (37, -21, 3, 77), (37, 21, 3, 77), 0, 15, 1),
        (48, (-6, 0, 0), (51, 0, 54, 22), (51, 0, 54, 22), 0, -11, 1), (60, *REST),
    ]
    yield 'cleave_pass', [
        (0, *REST), (5, (2, 14, 3), (51, 29, 10, 37), (14, 0, 23, 24), 27, 3, 1),
        (12, (-11, 15, 4), (135, 18, -10, 32), (62, -16, 7, 15), -25, -8, 1),
        (16, (-14, 9, 2), (151, 14, -12, 30), (74, -16, 7, 14), -41, -10, 1),
        (19, (5, 1, 0), (119, 2, 0, 9), (13, -3, 24, 24), 54, 0, 1),
        (20, (15, 0, 0), (93, 0, 0, 8), (-18, 0, 42, 15), 92, 8, 1),
        (22, (29, -11, -4), (59, -9, 3, 8), (-34, -13, 57, 7), 145, 19, 1),
        (27, (22, -15, -6), (49, -14, 8, 10), (-19, -8, 45, 10), 140, 12, 1),
        (32, (8, -7, -3), (23, -4, 12, 15), (0, 0, 24, 8), 118, 3, .02), (40, *REST),
    ]
    # Draw the grip back outside the right shoulder, not the tip. Counter the
    # torso yaw with the upper arm so the point stays on the target side.
    yield 'blade_throw', [
        (0, *REST),
        (5, (3, 9, 2), (34, 10, 20, 43), (14, 9, 21, 20), 54, 2, .8),
        (10, (-3, 19, 4), (86, -6, 14, 41), (42, 2, 17, 32), 60, -6, 1),
        (16, (-9, 21, 4), (135, -14, -21, 43), (66, -12, 12, 19), 72, -9, 1),
        (19, (-10, 20, 3), (143, -15, -32, 42), (70, -10, 10, 13), 77, -6, 1),
        (21, (-4, 12, 2), (141, -8, -15, 34), (45, -10, 16, 24), 81, -3, 1),
        (23, (6, 1, 0), (114, 0, -4, 16), (6, -4, 30, 23), 87, 0, 1),
        (24, (10, 0, 0), (96, 0, 0, 8), (-11, 0, 37, 17), 90, 1, 1),
        (27, (19, -16, -6), (67, -13, 0, 8), (-32, -10, 53, 8), 123, 7, .02),
        (32, (14, -14, -4), (43, -12, 6, 15), (-14, -9, 40, 13), 116, 5, .02),
        (39, (4, -4, -1), (13, -4, 14, 10), (5, -4, 23, 11), 98, 2, .02),
        (44, *REST),
    ]
    aim_r, aim_l = (76, 20, 0, 14), (76, -20, 0, 14)
    yield 'volley', [
        (0, *REST),
        (7, (-6, 0, 0), (25, 46, 0, 44), (25, -46, 0, 44), 43, -3, 1),
        (15, ZERO, aim_r, aim_l, 90, 3, 1),
        (20, ZERO, aim_r, aim_l, 90, 1, 1),
        (22, (-3, 0, 4), (58, 26, 0, 50), aim_l, 76, -3, 1),
        (27, ZERO, (62, 30, 0, 19), aim_l, 90, 2, 1),
        (32, ZERO, (50, 40, 0, 22), aim_l, 90, 1, 1),
        (34, (-4, 0, -5), (43, 38, 0, 18), (55, -26, 0, 54), 72, -4, 1),
        (39, ZERO, (24, 40, 0, 30), (35, -40, 0, 34), 98, 5, 1),
        (44, *REST),
    ]
    brace = (25, 24, 8, 82)
    aim = ((3, 0, 0), (81, 0, 0, 20), brace, 90, 1, 1)
    kick = ((-1, 0, 0), (68, 0, 0, 47), (23, 24, 8, 83), 82, -1, 1)
    yield 'healing_barrage', [
        (0, *REST),
        (5, (-3, 10, 3), (27, 29, 6, 51), (17, 12, 20, 43), 43, -3, .7),
        (10, *aim),
        # One tick of recoil after each shot, including the last one at 50.
        *((t, *(kick if t % 2 else aim)) for t in range(12, 52)),
        (52, *aim),
        (55, (4, 7, 2), (47, 17, 6, 34), (13, 14, 14, 49), 108, 6, .65),
        (58, (3, 5, 1), (21, 13, 9, 23), (8, 8, 19, 24), 118, 4, .02),
        (64, *REST),
    ]
    raise_pike = ((-8, 12, 2), (118, 12, 0, 12), (55, -12, 32, 25), 15, -14, 1)
    strike = ((14, 0, -3), (74, 0, 0, 11), (-22, -10, 47, 10), 177, 22, 1)
    yield 'impale', [
        (0, *REST), (8, (2, 6, 0), (48, 18, 0, 27), (20, 5, 29, 18), 22, -2, 1),
        (17, *raise_pike), (20, *raise_pike), (24, *strike),
        (27, (9, 0, 0), (83, 0, 0, 18), (12, 0, 40, 8), 164, 9, 1),
        (31, (0, 0, 4), (106, 0, 0, 17), (45, -5, 22, 28), 158, 3, 1),
        (34, *strike), (37, (9, 0, 2), (83, 0, 0, 18), (23, 0, 44, 8), 164, 8, 1),
        (41, (-2, 0, 5), (111, 0, 0, 17), (52, -3, 26, 25), 155, 1, 1),
        (44, *strike), (48, (13, 0, -4), (78, 0, 0, 10), (-8, 0, 36, 10), 170, 15, 1),
        (52, (5, 8, 0), (64, 10, 0, 19), (0, 0, 27, 6), 106, 7, .8),
        (56, *REST),
    ]
    gather = (34, -19, 4, 86), (34, 19, 4, 86)
    open_arms = (0, 0, 90, 6)
    yield 'corridor', [
        (0, *REST), (10, (9, 0, 0), *gather, 0, 16, 1),
        (24, (-10, 0, 0), (72, -12, 10, 61), (72, 12, 10, 61), 0, -18, 1),
        (29, (-11, 0, 0), (84, -11, 10, 60), (84, 11, 10, 60), 0, -23, 1),
        (30, (14, 0, 0), (32, 0, 40, 15), (32, 0, 40, 15), 0, 19, 1),
        (39, (6, 0, 0), (13, 0, 63, 8), (13, 0, 63, 8), 0, 10, 1),
        (50, (-3, 0, 0), open_arms, open_arms, 0, -5, 1), (62, *REST),
    ]
    trail = (-46, 0, 28, 9)
    yield 'return', [
        (0, ZERO, RELAX, RELAX, 3, 0, .02),
        (9, (9, 16, 9), *gather, 39, 8, 1), (18, (-6, 18, 6), open_arms, open_arms, 102, -9, 1),
        (20, (34, 0, 11), trail, trail, 58, 4, 1), (28, (31, 0, 8), trail, trail, 32, 4, 1),
        (32, (1, -24, -9), (24, -15, 50, 26), (10, 0, 87, 0), 86, 3, 1),
        (38, (-8, -15, -6), open_arms, open_arms, 106, -10, 1),
        (40, (34, 0, -11), trail, trail, 54, 3, 1), (48, (30, 0, -8), trail, trail, 32, 4, 1),
        (52, (14, 8, -3), (32, 0, 46, 10), (32, 0, 46, 10), 91, 12, 1),
        (60, ZERO, RELAX, RELAX, 5, 0, .02),
    ]
    yield 'eclipse', [
        (0, ZERO, RELAX, RELAX, 2, 0, .02), (10, ZERO, open_arms, open_arms, 76, -8, 1),
        (28, (12, 0, 0), *gather, 21, 22, 1), (38, (17, 0, 0), *gather, 8, 27, 1),
        (40, (-8, 0, 0), open_arms, open_arms, 92, -14, 1),
        (48, (-4, 0, 0), (26, 0, 96, 13), (26, 0, 96, 13), 78, -10, 1),
        (58, (-11, 0, 0), (135, 0, 17, 16), (135, 0, 17, 16), 42, -30, 1),
        (62, (11, 0, 0), (53, 0, 70, 6), (53, 0, 70, 6), 109, 9, 1),
        (68, (23, 0, 4), (5, 0, 34, 8), (8, 0, 31, 6), 43, 27, .65),
        (72, (28, 0, 5), (17, 0, 15, 8), (17, 0, 15, 8), 14, 38, .02),
        (90, (25, 0, 5), (16, 0, 15, 7), (16, 0, 15, 7), 14, 34, .02),
        (102, ZERO, RELAX, RELAX, 2, 0, .02),
    ]
    yield 'phase', [
        (0, *REST), (6, (11, 0, 0), *gather, 0, 20, 1),
        (12, (-10, 0, 0), (35, 0, 108, 14), (35, 0, 108, 14), 0, -28, 1),
        (16, (-3, 0, 0), open_arms, open_arms, 0, -9, 1), (20, *REST),
    ]
    prayer = (28, -22, 0, 106), (28, 22, 0, 106)
    reach = (132, 0, -12, 15)
    yield 'curtain', [
        (0, *REST), (8, (-5, 0, 0), (12, 0, 42, 18), (12, 0, 42, 18), 0, -18, 1),
        (16, (5, 0, 0), *prayer, 0, 14, 1), (26, (12, 0, 0), *prayer, 0, 32, 1),
        (33, (-4, 0, 0), (53, -19, 0, 86), (53, 19, 0, 86), 0, -19, 1),
        (40, (-13, 0, 0), reach, reach, 0, -42, 1),
        (48, (-9, 0, 0), (65, 0, 82, 17), (65, 0, 82, 17), 0, -27, 1),
        (56, (7, 0, 0), (25, 0, 63, 8), (25, 0, 63, 8), 0, 9, 1),
        (62, (15, 0, 2), (33, -27, 0, 96), (18, 0, 19, 12), 0, 27, 1),
        (68, (23, 0, 3), (38, -24, 2, 80), (24, 0, 14, 8), 0, 35, 1),
        (76, (30, 0, 3), (42, -21, 4, 62), (31, 0, 12, 6), 0, 41, 1),
        (80, (28, 0, 2), (39, -20, 5, 59), (29, 0, 12, 5), 0, 38, 1),
    ]
