import bpy
from bpy.props import FloatProperty, PointerProperty, StringProperty

from .importer import import_armature
from .retarget import bind_unrigged, retarget_rigged, scale_armature_to_height


class KINETICCAP_OT_import_armature(bpy.types.Operator):
    bl_idname = "kineticcap.import_armature"
    bl_label = "1. Import armature"
    bl_options = {"REGISTER", "UNDO"}

    def execute(self, context):
        path = context.scene.kineticcap_filepath
        if not path:
            self.report({"ERROR"}, "Choose a .glb, .bvh, or .rig.json file.")
            return {"CANCELLED"}
        try:
            arm = import_armature(path)
            context.scene.kineticcap_source = arm
            scale_armature_to_height(arm, context.scene.kineticcap_height_cm / 100.0)
        except Exception as exc:
            self.report({"ERROR"}, str(exc))
            return {"CANCELLED"}
        return {"FINISHED"}


class KINETICCAP_OT_auto_map(bpy.types.Operator):
    bl_idname = "kineticcap.auto_map_armature"
    bl_label = "Auto-map armature"
    bl_options = {"REGISTER", "UNDO"}

    def execute(self, context):
        source = context.scene.kineticcap_source
        mesh = context.scene.kineticcap_target
        if source is None or mesh is None or len(mesh.data.vertices) == 0:
            self.report({"ERROR"}, "Pick a source armature and a mesh that has vertices.")
            return {"CANCELLED"}
        if mesh.find_armature() is None:
            note = bind_unrigged(mesh, source)
        else:
            note = retarget_rigged(source, mesh)
        self.report({"INFO"}, note)
        return {"FINISHED"}


class KINETICCAP_OT_apply_mocap(bpy.types.Operator):
    bl_idname = "kineticcap.apply_mocap"
    bl_label = "Apply mocap"
    bl_options = {"REGISTER", "UNDO"}
    filepath: StringProperty(subtype="FILE_PATH")
    subject_height_cm: FloatProperty(default=175.0)

    def execute(self, context):
        path = self.filepath or context.scene.kineticcap_filepath
        height = self.subject_height_cm or context.scene.kineticcap_height_cm
        mesh = context.scene.kineticcap_target
        if not path:
            self.report({"ERROR"}, "Choose an armature file.")
            return {"CANCELLED"}
        if mesh is None or len(mesh.data.vertices) == 0:
            self.report({"ERROR"}, "The target mesh has no vertices.")
            return {"CANCELLED"}
        try:
            arm = import_armature(path)
            context.scene.kineticcap_source = arm
            scale_armature_to_height(arm, height / 100.0)
            if mesh.find_armature() is None:
                note = bind_unrigged(mesh, arm)
            else:
                note = retarget_rigged(arm, mesh)
        except Exception as exc:
            self.report({"ERROR"}, str(exc))
            return {"CANCELLED"}
        self.report({"INFO"}, note)
        return {"FINISHED"}


class KINETICCAP_OT_export_fbx(bpy.types.Operator):
    bl_idname = "kineticcap.export_baked_fbx"
    bl_label = "Export baked FBX"
    bl_options = {"REGISTER", "UNDO"}
    filepath: StringProperty(subtype="FILE_PATH", default="kineticcap.fbx")

    def execute(self, context):
        bpy.ops.export_scene.fbx(filepath=self.filepath, add_leaf_bones=False, bake_anim=True)
        return {"FINISHED"}
