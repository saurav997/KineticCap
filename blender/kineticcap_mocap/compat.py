"""F-curve access that works on Blender 5.2 slotted actions and on older flat actions."""


def iter_action_fcurves(obj):
    ad = getattr(obj, "animation_data", None)
    if not ad or not ad.action:
        return
    action = ad.action
    if hasattr(action, "fcurves"):
        yield from action.fcurves
        return
    slot = getattr(ad, "action_slot", None)
    try:
        from bpy_extras import anim_utils
        if slot is not None:
            bag = anim_utils.action_get_channelbag_for_slot(action, slot)
            if bag is not None:
                yield from bag.fcurves
                return
    except Exception:
        pass
    if hasattr(action, "layers"):
        for layer in action.layers:
            for strip in getattr(layer, "strips", ()):
                for bag in getattr(strip, "channelbags", ()):
                    if slot is None or getattr(bag, "slot", None) == slot:
                        yield from bag.fcurves
