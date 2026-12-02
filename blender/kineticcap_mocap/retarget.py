import bpy

MAPS = {
    "kineticcap": {
        "Hips": "Hips",
        "Chest": "Chest",
        "LeftUpArm": "LeftUpArm",
        "RightUpArm": "RightUpArm",
        "LeftUpLeg": "LeftUpLeg",
        "RightUpLeg": "RightUpLeg",
        "LeftLowLeg": "LeftLowLeg",
        "RightLowLeg": "RightLowLeg",
    },
    "mixamo": {
        "Hips": "mixamorig:Hips",
        "Chest": "mixamorig:Spine2",
        "LeftUpArm": "mixamorig:LeftArm",
        "RightUpArm": "mixamorig:RightArm",
        "LeftUpLeg": "mixamorig:LeftUpLeg",
        "RightUpLeg": "mixamorig:RightUpLeg",
        "LeftLowLeg": "mixamorig:LeftLeg",
        "RightLowLeg": "mixamorig:RightLeg",
    },
    "rigify": {
        "Hips": "DEF-spine",
        "Chest": "DEF-spine.003",
        "LeftUpArm": "DEF-upper_arm.L",
        "RightUpArm": "DEF-upper_arm.R",
        "LeftUpLeg": "DEF-thigh.L",
        "RightUpLeg": "DEF-thigh.R",
        "LeftLowLeg": "DEF-shin.L",
        "RightLowLeg": "DEF-shin.R",
    },
}


def detect_map(armature):
    names = {bone.name for bone in armature.data.bones}
    if any(name.startswith("mixamorig:") for name in names):
        return MAPS["mixamo"]
    if any(name.startswith("DEF-") for name in names):
        return MAPS["rigify"]
    return MAPS["kineticcap"]


def scale_armature_to_height(armature, height_m: float):
    bpy.context.view_layer.update()
    zs = [armature.matrix_world @ bone.head_local for bone in []]
    points = []
    for bone in armature.data.bones:
        points.append(armature.matrix_world @ bone.head_local)
        points.append(armature.matrix_world @ bone.tail_local)
    if not points:
        return
    zmin = min(p.z for p in points)
    zmax = max(p.z for p in points)
    span = max(zmax - zmin, 1e-4)
    armature.scale = tuple(armature.scale[i] * (height_m / span) for i in range(3))
    bpy.context.view_layer.update()


def bind_unrigged(mesh, armature):
    bpy.ops.object.select_all(action="DESELECT")
    mesh.select_set(True)
    armature.select_set(True)
    bpy.context.view_layer.objects.active = armature
    try:
        bpy.ops.object.parent_set(type="ARMATURE_AUTO")
    except Exception:
        bpy.ops.object.parent_set(type="ARMATURE_ENVELOPE")
    weighted = any(len(v.groups) > 0 for v in mesh.data.vertices)
    if not weighted:
        bpy.ops.object.parent_set(type="ARMATURE_ENVELOPE")
        return "Envelope weights were used because bone heat did not bind this mesh."
    return "Automatic bone heat weights were applied."


def retarget_rigged(source, target_mesh):
    target = target_mesh.find_armature()
    if target is None:
        raise RuntimeError("The mesh has no armature.")
    mapping = detect_map(target)
    bpy.ops.object.select_all(action="DESELECT")
    target.select_set(True)
    bpy.context.view_layer.objects.active = target
    bpy.ops.object.mode_set(mode="POSE")
    for src_name, dst_name in mapping.items():
        src = source.pose.bones.get(src_name)
        dst = target.pose.bones.get(dst_name)
        if src is None or dst is None:
            continue
        copy = dst.constraints.new("COPY_ROTATION")
        copy.target = source
        copy.subtarget = src_name
    hips = target.pose.bones.get(mapping["Hips"])
    if hips is not None:
        loc = hips.constraints.new("COPY_LOCATION")
        loc.target = source
        loc.subtarget = "Hips"
    start = bpy.context.scene.frame_start
    end = max(bpy.context.scene.frame_end, start + 1)
    bpy.ops.nla.bake(
        frame_start=start,
        frame_end=end,
        only_selected=False,
        visual_keying=True,
        clear_constraints=True,
        bake_types={"POSE"},
    )
    bpy.ops.object.mode_set(mode="OBJECT")
    return "Mocap was baked onto the target rig."
