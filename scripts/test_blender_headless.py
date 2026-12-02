"""Headless Blender 5.2 check for a KineticCap armature. Run only inside blender.exe."""
import sys
from pathlib import Path

import bpy
from mathutils import Vector

argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
args = {}
tokens = iter(argv)
for token in tokens:
    if token.startswith("--"):
        args[token[2:]] = next(tokens, "")

addon = Path(__file__).resolve().parents[1] / "blender"
if str(addon) not in sys.path:
    sys.path.insert(0, str(addon))
import kineticcap_mocap
from kineticcap_mocap import compat

kineticcap_mocap.register()


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def armature_height(arm):
    points = []
    for bone in arm.data.bones:
        points.append(arm.matrix_world @ bone.head_local)
        points.append(arm.matrix_world @ bone.tail_local)
    zs = [point.z for point in points]
    return max(zs) - min(zs)


def world_bounds(mesh):
    points = [mesh.matrix_world @ Vector(corner) for corner in mesh.bound_box]
    return (
        min(point.z for point in points),
        max(point.z for point in points),
    )


def fresh_sphere(name):
    bpy.ops.mesh.primitive_uv_sphere_add(segments=24, ring_count=16, radius=0.85, location=(0, 0, 0.9))
    mesh = bpy.context.active_object
    mesh.name = name
    return mesh


def apply_unrigged(path, height_cm):
    mesh = fresh_sphere("UnriggedBody")
    bpy.context.scene.kineticcap_target = mesh
    result = bpy.ops.kineticcap.apply_mocap(filepath=path, subject_height_cm=height_cm)
    require(result == {"FINISHED"}, f"apply_mocap failed for {path}: {result}")
    arm = bpy.context.scene.kineticcap_source
    height = armature_height(arm)
    require(abs(height - height_cm / 100.0) <= 0.03, f"height {height:.3f} m is outside 1.82 ± 0.03")
    require(mesh.modifiers.get("Armature") is not None or any(mod.type == "ARMATURE" for mod in mesh.modifiers), "no armature modifier")
    require(len(mesh.vertex_groups) >= 10, f"only {len(mesh.vertex_groups)} vertex groups")
    bpy.context.scene.frame_set(1)
    low1, high1 = world_bounds(mesh)
    peak = max(2, bpy.context.scene.frame_end // 2)
    bpy.context.scene.frame_set(peak)
    low2, high2 = world_bounds(mesh)
    require(abs((high2 - low2) - (high1 - low1)) > 1e-4 or abs(low2 - low1) > 1e-4, "mesh bounds did not change across frames")
    print(f"KINETICCAP_UNRIGGED {Path(path).name} height={height:.3f} groups={len(mesh.vertex_groups)}")


def make_mixamo_target():
    arm_data = bpy.data.armatures.new("MixamoArm")
    rig = bpy.data.objects.new("MixamoRig", arm_data)
    bpy.context.scene.collection.objects.link(rig)
    bpy.context.view_layer.objects.active = rig
    bpy.ops.object.mode_set(mode="EDIT")
    specs = [
        ("mixamorig:Hips", None, (0, 0, 0.95), (0, 0, 1.05)),
        ("mixamorig:Spine2", "mixamorig:Hips", (0, 0, 1.05), (0, 0, 1.35)),
        ("mixamorig:LeftArm", "mixamorig:Spine2", (0.15, 0, 1.35), (0.45, 0, 1.35)),
        ("mixamorig:RightArm", "mixamorig:Spine2", (-0.15, 0, 1.35), (-0.45, 0, 1.35)),
        ("mixamorig:LeftUpLeg", "mixamorig:Hips", (0.1, 0, 0.95), (0.1, 0, 0.5)),
        ("mixamorig:LeftLeg", "mixamorig:LeftUpLeg", (0.1, 0, 0.5), (0.1, 0, 0.08)),
        ("mixamorig:RightUpLeg", "mixamorig:Hips", (-0.1, 0, 0.95), (-0.1, 0, 0.5)),
        ("mixamorig:RightLeg", "mixamorig:RightUpLeg", (-0.1, 0, 0.5), (-0.1, 0, 0.08)),
    ]
    edit = {}
    for name, parent, head, tail in specs:
        bone = arm_data.edit_bones.new(name)
        bone.head = head
        bone.tail = tail
        if parent:
            bone.parent = edit[parent]
        edit[name] = bone
    bpy.ops.object.mode_set(mode="OBJECT")
    mesh = fresh_sphere("MixamoBody")
    for name, _, _, _ in specs:
        mesh.vertex_groups.new(name=name)
    mesh.parent = rig
    modifier = mesh.modifiers.new("Armature", "ARMATURE")
    modifier.object = rig
    return mesh, rig


def apply_mixamo(path, height_cm):
    mesh, rig = make_mixamo_target()
    bpy.context.scene.kineticcap_target = mesh
    result = bpy.ops.kineticcap.apply_mocap(filepath=path, subject_height_cm=height_cm)
    require(result == {"FINISHED"}, f"mixamo apply failed: {result}")
    curves = list(compat.iter_action_fcurves(rig))
    require(len(curves) > 0, "no baked pose fcurves")
    longest = max(len(curve.keyframe_points) for curve in curves)
    require(longest > 10, f"only {longest} keyframes")
    print(f"KINETICCAP_MIXAMO curves={len(curves)} keys={longest}")


def main():
    glb = args.get("glb")
    bvh = args.get("bvh")
    require(glb and bvh, "Pass --glb and --bvh")
    height = float(args.get("height", "182"))
    apply_unrigged(glb, height)
    apply_unrigged(bvh, height)
    apply_mixamo(glb, height)
    out = Path(__file__).resolve().parents[1] / "captures"
    out.mkdir(exist_ok=True)
    image = out / "blender_mocap_verified.png"
    bpy.context.scene.render.engine = "BLENDER_WORKBENCH"
    bpy.context.scene.render.filepath = str(image)
    bpy.context.scene.render.resolution_x = 640
    bpy.context.scene.render.resolution_y = 480
    bpy.ops.render.render(write_still=True)
    require(image.exists() and image.stat().st_size > 1000, "preview frame was not written")
    print("KINETICCAP_BLENDER_OK")


main()
