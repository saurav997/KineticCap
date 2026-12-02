bl_info = {
    "name": "KineticCap Mocap",
    "author": "KineticCap",
    "version": (1, 0, 0),
    "blender": (3, 6, 0),
    "location": "View3D > Sidebar > KineticCap",
    "description": "Import a KineticCap glTF, BVH, or rig JSON and apply it to a mesh",
    "category": "Animation",
}

import bpy
from bpy.props import FloatProperty, PointerProperty, StringProperty

from . import operators, ui_panel


CLASSES = (
    operators.KINETICCAP_OT_import_armature,
    operators.KINETICCAP_OT_auto_map,
    operators.KINETICCAP_OT_apply_mocap,
    operators.KINETICCAP_OT_export_fbx,
    ui_panel.KINETICCAP_PT_panel,
)


def register():
    for cls in CLASSES:
        bpy.utils.register_class(cls)
    bpy.types.Scene.kineticcap_height_cm = FloatProperty(name="Subject height (cm)", default=175.0, min=100.0, max=240.0)
    bpy.types.Scene.kineticcap_filepath = StringProperty(name="Armature file", subtype="FILE_PATH")
    bpy.types.Scene.kineticcap_target = PointerProperty(name="Target mesh", type=bpy.types.Object, poll=lambda _self, obj: obj.type == "MESH")
    bpy.types.Scene.kineticcap_source = PointerProperty(name="Source armature", type=bpy.types.Object)


def unregister():
    for cls in reversed(CLASSES):
        bpy.utils.unregister_class(cls)
    del bpy.types.Scene.kineticcap_height_cm
    del bpy.types.Scene.kineticcap_filepath
    del bpy.types.Scene.kineticcap_target
    del bpy.types.Scene.kineticcap_source
