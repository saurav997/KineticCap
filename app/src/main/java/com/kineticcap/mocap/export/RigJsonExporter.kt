package com.kineticcap.mocap.export

import com.kineticcap.mocap.domain.model.CaptureSession
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object RigJsonExporter {
    fun export(session: CaptureSession, config: ArmatureExportConfig): String {
        val clip = ArmaturePoseSolver.solve(session, config, ArmatureRest.TPose)
        return buildJsonObject {
            put("schema", "kineticcap.armature.v1")
            put("subjectHeightCm", config.subjectHeightCm)
            put("fps", session.fps)
            put("frameCount", clip.timesSec.size)
            put("reconstruction", session.reconstruction.name)
            put("coordinateSystem", "glTF_RightHanded_YUp_ZForward_Meters")
            put("joints", buildJsonArray {
                for (j in 0 until ArmatureHierarchy.JOINT_COUNT) {
                    add(buildJsonObject {
                        put("index", j)
                        put("name", ArmatureHierarchy.NAMES[j])
                        put("parentIndex", ArmatureHierarchy.PARENT[j])
                        put("restOffsetM", buildJsonArray {
                            add(JsonPrimitive(clip.restOffsetM[j][0]))
                            add(JsonPrimitive(clip.restOffsetM[j][1]))
                            add(JsonPrimitive(clip.restOffsetM[j][2]))
                        })
                    })
                }
            })
            put("frames", buildJsonArray {
                for (f in clip.timesSec.indices) {
                    add(buildJsonObject {
                        put("tSec", clip.timesSec[f])
                        put("rootTranslationM", buildJsonArray {
                            add(JsonPrimitive(clip.rootTranslationM[f][0]))
                            add(JsonPrimitive(clip.rootTranslationM[f][1]))
                            add(JsonPrimitive(clip.rootTranslationM[f][2]))
                        })
                        put("localRotationsQuatXYZW", buildJsonArray {
                            for (j in 0 until ArmatureHierarchy.JOINT_COUNT) {
                                add(buildJsonArray {
                                    val o = j * 4
                                    add(JsonPrimitive(clip.localQuat[f][o]))
                                    add(JsonPrimitive(clip.localQuat[f][o + 1]))
                                    add(JsonPrimitive(clip.localQuat[f][o + 2]))
                                    add(JsonPrimitive(clip.localQuat[f][o + 3]))
                                })
                            }
                        })
                    })
                }
            })
        }.toString()
    }
}
