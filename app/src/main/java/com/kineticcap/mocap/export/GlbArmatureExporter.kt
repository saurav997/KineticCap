package com.kineticcap.mocap.export

import com.kineticcap.mocap.domain.model.CaptureSession
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.ByteBuffer
import java.nio.ByteOrder

object GlbArmatureExporter {
    fun export(session: CaptureSession, config: ArmatureExportConfig): ByteArray {
        val clip = ArmaturePoseSolver.solve(session, config, ArmatureRest.TPose)
        val n = clip.timesSec.size
        val joints = ArmatureHierarchy.JOINT_COUNT
        val ibmFloats = joints * 16
        val timeFloats = n
        val transFloats = n * 3
        val rotFloats = joints * n * 4
        val meshVerts = joints * 3
        val meshPos = meshVerts * 3
        val meshJoints = meshVerts * 4
        val meshWeights = meshVerts * 4
        val meshIdx = joints * 3
        val binFloats = ibmFloats + timeFloats + transFloats + rotFloats + meshPos + meshWeights
        val bin = ByteBuffer.allocate(binFloats * 4 + meshJoints + meshIdx * 2 + 16).order(ByteOrder.LITTLE_ENDIAN)

        val world = Array(joints) { FloatArray(3) }
        for (j in 0 until joints) {
            val parent = ArmatureHierarchy.PARENT[j]
            val off = clip.restOffsetM[j]
            if (parent < 0) {
                world[j] = off.copyOf()
            } else {
                world[j] = floatArrayOf(world[parent][0] + off[0], world[parent][1] + off[1], world[parent][2] + off[2])
            }
            bin.putFloat(1f); bin.putFloat(0f); bin.putFloat(0f); bin.putFloat(0f)
            bin.putFloat(0f); bin.putFloat(1f); bin.putFloat(0f); bin.putFloat(0f)
            bin.putFloat(0f); bin.putFloat(0f); bin.putFloat(1f); bin.putFloat(0f)
            bin.putFloat(-world[j][0]); bin.putFloat(-world[j][1]); bin.putFloat(-world[j][2]); bin.putFloat(1f)
        }
        val timeStart = bin.position()
        for (t in clip.timesSec) bin.putFloat(t)
        val transStart = bin.position()
        for (f in 0 until n) {
            bin.putFloat(clip.rootTranslationM[f][0])
            bin.putFloat(clip.rootTranslationM[f][1])
            bin.putFloat(clip.rootTranslationM[f][2])
        }
        val rotStart = bin.position()
        for (j in 0 until joints) {
            for (f in 0 until n) {
                val o = j * 4
                bin.putFloat(clip.localQuat[f][o])
                bin.putFloat(clip.localQuat[f][o + 1])
                bin.putFloat(clip.localQuat[f][o + 2])
                bin.putFloat(clip.localQuat[f][o + 3])
            }
        }
        val posStart = bin.position()
        for (j in 0 until joints) {
            val w = world[j]
            bin.putFloat(w[0]); bin.putFloat(w[1]); bin.putFloat(w[2])
            bin.putFloat(w[0] + 0.01f); bin.putFloat(w[1] + 0.02f); bin.putFloat(w[2])
            bin.putFloat(w[0]); bin.putFloat(w[1]); bin.putFloat(w[2] + 0.02f)
        }
        val jointStart = bin.position()
        for (j in 0 until joints) {
            repeat(3) {
                bin.put(j.toByte()); bin.put(0); bin.put(0); bin.put(0)
            }
        }
        val weightStart = bin.position()
        repeat(meshVerts) {
            bin.putFloat(1f); bin.putFloat(0f); bin.putFloat(0f); bin.putFloat(0f)
        }
        val indexStart = bin.position()
        for (j in 0 until joints) {
            val b = j * 3
            bin.putShort(b.toShort()); bin.putShort((b + 1).toShort()); bin.putShort((b + 2).toShort())
        }
        while (bin.position() % 4 != 0) bin.put(0)
        val binBytes = ByteArray(bin.position())
        bin.rewind()
        bin.get(binBytes)

        val accessors = buildJsonArray {
            add(accessor(0, joints, "MAT4", 5126, joints * 64, 0))
            add(accessor(1, n, "SCALAR", 5126, n * 4, timeStart, listOf(0f), listOf(clip.timesSec.last())))
            add(accessor(2, n, "VEC3", 5126, n * 12, transStart))
            for (j in 0 until joints) {
                add(accessor(3 + j, n, "VEC4", 5126, n * 16, rotStart + j * n * 16))
            }
            val meshBase = 3 + joints
            add(accessor(meshBase, meshVerts, "VEC3", 5126, meshPos * 4, posStart))
            add(accessor(meshBase + 1, meshVerts, "VEC4", 5121, meshJoints, jointStart))
            add(accessor(meshBase + 2, meshVerts, "VEC4", 5126, meshWeights * 4, weightStart))
            add(accessor(meshBase + 3, meshIdx, "SCALAR", 5123, meshIdx * 2, indexStart))
        }
        val posAcc = 3 + joints
        val json = buildJsonObject {
            put("asset", buildJsonObject {
                put("version", "2.0")
                put("generator", "KineticCap Android Armature Exporter")
                put("extras", buildJsonObject {
                    put("subjectHeightCm", config.subjectHeightCm)
                    put("reconstruction", session.reconstruction.name)
                    put("fps", session.fps)
                    put("trialId", session.trialId ?: session.id)
                })
            })
            put("scene", 0)
            put("scenes", buildJsonArray { add(buildJsonObject { put("nodes", buildJsonArray { add(JsonPrimitive(0)); add(JsonPrimitive(18)) }) }) })
            put("nodes", nodes(clip.restOffsetM))
            put("skins", buildJsonArray {
                add(buildJsonObject {
                    put("name", "KineticCapHumanoid")
                    put("skeleton", 0)
                    put("inverseBindMatrices", 0)
                    put("joints", buildJsonArray { for (j in 0 until joints) add(JsonPrimitive(j)) })
                })
            })
            put("meshes", buildJsonArray {
                add(buildJsonObject {
                    put("name", "BonePreview")
                    put("primitives", buildJsonArray {
                        add(buildJsonObject {
                            put("attributes", buildJsonObject {
                                put("POSITION", posAcc)
                                put("JOINTS_0", posAcc + 1)
                                put("WEIGHTS_0", posAcc + 2)
                            })
                            put("indices", posAcc + 3)
                            put("mode", 4)
                        })
                    })
                })
            })
            put("animations", buildJsonArray {
                add(buildJsonObject {
                    put("name", "MocapTake")
                    put("samplers", buildJsonArray {
                        add(buildJsonObject { put("input", 1); put("output", 2); put("interpolation", "LINEAR") })
                        for (j in 0 until joints) {
                            add(buildJsonObject { put("input", 1); put("output", 3 + j); put("interpolation", "LINEAR") })
                        }
                    })
                    put("channels", buildJsonArray {
                        add(buildJsonObject {
                            put("sampler", 0)
                            put("target", buildJsonObject { put("node", 0); put("path", "translation") })
                        })
                        for (j in 0 until joints) {
                            add(buildJsonObject {
                                put("sampler", j + 1)
                                put("target", buildJsonObject { put("node", j); put("path", "rotation") })
                            })
                        }
                    })
                })
            })
            put("buffers", buildJsonArray { add(buildJsonObject { put("byteLength", binBytes.size) }) })
            put("bufferViews", buildJsonArray {
                add(view(0, ibmFloats * 4))
                add(view(timeStart, n * 4))
                add(view(transStart, n * 12))
                for (j in 0 until joints) add(view(rotStart + j * n * 16, n * 16))
                add(view(posStart, meshPos * 4))
                add(view(jointStart, meshJoints))
                add(view(weightStart, meshWeights * 4))
                add(view(indexStart, meshIdx * 2))
            })
            put("accessors", accessors)
        }.toString().toByteArray(Charsets.UTF_8)
        val jsonPad = ByteArray((4 - json.size % 4) % 4) { 0x20 }
        val jsonChunk = json + jsonPad
        val binPad = ByteArray((4 - binBytes.size % 4) % 4)
        val binChunk = binBytes + binPad
        val total = 12 + 8 + jsonChunk.size + 8 + binChunk.size
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67)
        out.putInt(2)
        out.putInt(total)
        out.putInt(jsonChunk.size)
        out.putInt(0x4E4F534A)
        out.put(jsonChunk)
        out.putInt(binChunk.size)
        out.putInt(0x004E4942)
        out.put(binChunk)
        return out.array()
    }

    fun summary(bytes: ByteArray, config: ArmatureExportConfig, session: CaptureSession): String {
        val kb = bytes.size / 1024f
        return "GLB v2.0 | %.1f KB | 18 joints | height=%.1f cm | %d frames @ %.1f fps".format(
            kb, config.subjectHeightCm, session.frames.size, session.fps
        )
    }

    private fun nodes(rest: Array<FloatArray>) = buildJsonArray {
        val children = Array(ArmatureHierarchy.JOINT_COUNT) { mutableListOf<Int>() }
        for (j in 1 until ArmatureHierarchy.JOINT_COUNT) children[ArmatureHierarchy.PARENT[j]].add(j)
        for (j in 0 until ArmatureHierarchy.JOINT_COUNT) {
            add(buildJsonObject {
                put("name", ArmatureHierarchy.NAMES[j])
                put("translation", buildJsonArray {
                    add(JsonPrimitive(rest[j][0])); add(JsonPrimitive(rest[j][1])); add(JsonPrimitive(rest[j][2]))
                })
                put("rotation", buildJsonArray {
                    add(JsonPrimitive(0)); add(JsonPrimitive(0)); add(JsonPrimitive(0)); add(JsonPrimitive(1))
                })
                if (children[j].isNotEmpty()) {
                    put("children", buildJsonArray { children[j].forEach { add(JsonPrimitive(it)) } })
                }
            })
        }
        add(buildJsonObject {
            put("name", "KineticCapArmatureRoot")
            put("mesh", 0)
            put("skin", 0)
        })
    }

    private fun view(offset: Int, length: Int) = buildJsonObject {
        put("buffer", 0)
        put("byteOffset", offset)
        put("byteLength", length)
    }

    private fun accessor(
        view: Int,
        count: Int,
        type: String,
        component: Int,
        byteSize: Int,
        offset: Int,
        min: List<Float>? = null,
        max: List<Float>? = null
    ) = buildJsonObject {
        put("bufferView", view)
        put("componentType", component)
        put("count", count)
        put("type", type)
        if (min != null) put("min", buildJsonArray { min.forEach { add(JsonPrimitive(it)) } })
        if (max != null) put("max", buildJsonArray { max.forEach { add(JsonPrimitive(it)) } })
        if (byteSize < 0 || offset < 0) put("byteOffset", offset)
    }
}
