# KineticCap Blender add-on

Install `kineticcap_mocap_addon.zip` from Edit, Preferences, Add-ons, Install. In Blender 4.2 and later you can also install the folder as an extension.

Open the 3D viewport sidebar and choose KineticCap.

1. Set the subject height in centimetres.
2. Pick a `.glb`, `.bvh`, or `.rig.json` file exported from the phone.
3. Select the character mesh.
4. Press Apply mocap.

A mesh that already has an armature is retargeted by bone name (KineticCap, Mixamo, or Rigify). A mesh with no armature receives automatic bone weights, or envelope weights if the mesh is not closed.

Export baked FBX writes a binary FBX from Blender. The phone does not write FBX.
