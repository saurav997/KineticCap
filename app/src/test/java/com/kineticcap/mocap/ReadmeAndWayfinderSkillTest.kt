package com.kineticcap.mocap

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Reads the shipped README and the local Wayfinder skill from disk.
 */
class ReadmeAndWayfinderSkillTest {

    @Test
    fun readmeImagesResolveAndSkillUpdatesTheReadmeWithTheLog() {
        val root = repoRoot()
        val readmeFile = File(root, "README.md")
        val skillFile = File(root, ".cursor/skills/wayfinder/SKILL.md")
        val readme = readmeFile.readText()
        val skill = skillFile.readText()

        val imageLinks = Regex("""!\[[^\]]*]\(([^)]+)\)""").findAll(readme).map { it.groupValues[1] }.toList()
        assertTrue("README needs the five generated shots", imageLinks.size >= 5)
        imageLinks.forEach { link ->
            val path = link.substringBefore("?").replace('\\', '/')
            val image = File(root, path)
            assertTrue("missing image $path", image.isFile)
            assertTrue("image $path is empty or tiny (${image.length()} bytes)", image.length() > 10_000L)
        }

        listOf(
            "Record, Setup, Sessions, Guide, and Settings",
            "joint armature overlay",
            "#19B3A6",
            "#F08C3A",
            "goniometer arcs",
            "MediaPipe Lite",
            "MediaPipe Full",
            "MediaPipe Heavy",
            "falls back to Full",
            "RTMPose-m",
            "kinematic reference twin",
            "widest field of view",
            "Pinch",
            "Wide",
            "height and mass",
            "neutral pose",
            ".trc",
            ".mot",
            ".bvh",
            ".csv",
            ".json",
            "local Python processing server",
            "in-app guide",
            "ring eases down",
            "name walks into the spot it left"
        ).forEach { phrase ->
            assertTrue("README is missing: $phrase", readme.contains(phrase))
        }

        val notFinished = readme.indexOf("## Not finished")
        assertTrue("README needs a Not finished section", notFinished >= 0)
        listOf(
            "trained marker augmenter",
            "real OpenSim scale and IK",
            "session video"
        ).forEach { phrase ->
            val at = readme.indexOf(phrase)
            assertTrue("unfinished item missing: $phrase", at > notFinished)
        }

        assertTrue(
            "Wayfinder must update the README on every invocation, with the log",
            skill.contains("Every invocation updates README.md in the same pass as `.wayfinder/log.md`.")
        )
    }

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            if (File(dir, "README.md").isFile && File(dir, ".cursor/skills/wayfinder/SKILL.md").isFile) {
                return dir
            }
            dir = dir.parentFile ?: return dir
        }
        throw AssertionError("repo root not found from ${System.getProperty("user.dir")}")
    }
}
