import bpy


class KINETICCAP_PT_panel(bpy.types.Panel):
    bl_label = "KineticCap"
    bl_idname = "KINETICCAP_PT_panel"
    bl_space_type = "VIEW_3D"
    bl_region_type = "UI"
    bl_category = "KineticCap"

    def draw(self, context):
        layout = self.layout
        scene = context.scene
        layout.prop(scene, "kineticcap_height_cm")
        layout.prop(scene, "kineticcap_filepath")
        layout.operator("kineticcap.import_armature")
        layout.prop(scene, "kineticcap_target")
        layout.operator("kineticcap.auto_map_armature")
        layout.operator("kineticcap.apply_mocap")
        layout.operator("kineticcap.export_baked_fbx")
