import json
import bpy


def import_armature(filepath: str):
    path = bpy.path.abspath(filepath)
    lower = path.lower()
    before = set(bpy.data.objects)
    if lower.endswith(".bvh"):
        bpy.ops.import_anim.bvh(
            filepath=path,
            global_scale=0.01,
            use_fps_scale=True,
            update_scene_fps=True,
            update_scene_duration=True,
        )
    elif lower.endswith(".glb") or lower.endswith(".gltf"):
        bpy.ops.import_scene.gltf(filepath=path)
    elif lower.endswith(".rig.json"):
        _import_rig_json(path)
    else:
        raise ValueError("Use a .glb, .bvh, or .rig.json file.")
    created = [obj for obj in bpy.data.objects if obj not in before]
    arm = next((obj for obj in created if obj.type == "ARMATURE"), None)
    if arm is None:
        arm = next((obj for obj in bpy.data.objects if obj.type == "ARMATURE"), None)
    if arm is None:
        raise RuntimeError("The file did not produce an armature.")
    return arm


def _import_rig_json(path: str):
    with open(path, "r", encoding="utf-8") as handle:
        doc = json.load(handle)
    arm_data = bpy.data.armatures.new("KineticCap")
    obj = bpy.data.objects.new("KineticCap", arm_data)
    bpy.context.scene.collection.objects.link(obj)
    bpy.context.view_layer.objects.active = obj
    bpy.ops.object.mode_set(mode="EDIT")
    bones = {}
    for joint in doc["joints"]:
        bone = arm_data.edit_bones.new(joint["name"])
        parent = joint["parentIndex"]
        offset = joint["restOffsetM"]
        head = (0.0, 0.0, 0.0) if parent < 0 else bones[doc["joints"][parent]["name"]].tail
        # Blender is Z-up. Rig is Y-up, Z-forward. Map (x, y, z) -> (x, -z, y).
        tail = (head[0] + offset[0], head[1] - offset[2], head[2] + offset[1])
        bone.head = head
        bone.tail = tail if (tail[0], tail[1], tail[2]) != head else (head[0], head[1], head[2] + 0.1)
        if parent >= 0:
            bone.parent = bones[doc["joints"][parent]["name"]]
        bones[joint["name"]] = bone
    bpy.ops.object.mode_set(mode="OBJECT")
    fps = float(doc.get("fps", 30))
    bpy.context.scene.render.fps = int(round(fps))
    frames = doc.get("frames", [])
    if not frames:
        return
    obj.animation_data_create()
    action = bpy.data.actions.new("KineticCapTake")
    obj.animation_data.action = action
    if hasattr(obj.animation_data, "action_slot") and hasattr(action, "slots"):
        try:
            slot = action.slots.new(id_type="OBJECT", name="KineticCap")
            obj.animation_data.action_slot = slot
        except Exception:
            pass
    for index, frame in enumerate(frames):
        bpy.context.scene.frame_set(index + 1)
        root = frame.get("rootTranslationM", [0, 0, 0])
        obj.location = (root[0], -root[2], root[1])
        obj.keyframe_insert(data_path="location", frame=index + 1)
    bpy.context.scene.frame_end = max(1, len(frames))
