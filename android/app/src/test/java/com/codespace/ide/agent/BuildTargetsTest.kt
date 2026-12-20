package com.codespace.ide.agent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BuildTargetsTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun aGradleProjectGetsItsOwnWrapperCommandsNotAGuess() {
        val root = tmp.newFolder()
        File(root, "gradlew").writeText("#!/bin/sh\n")
        val targets = BuildTargets.detect(root)
        assertEquals("./gradlew assembleDebug", targets.first { it.kind == "build" }.command)
        assertEquals("./gradlew test", targets.first { it.kind == "test" }.command)
        assertEquals("gradlew", targets.first().evidence)
    }

    @Test
    fun npmScriptsAreTakenByTheirRealNames() {
        val root = tmp.newFolder()
        File(root, "package.json").writeText(
            "{\"scripts\":{\"build\":\"tsc\",\"test:unit\":\"vitest run\",\"lint\":\"eslint .\"}}",
        )
        val targets = BuildTargets.detect(root)
        assertTrue(targets.any { it.command == "npm run build" })
        assertTrue("the script that exists, not `npm test`", targets.any { it.command == "npm run test:unit" })
        assertFalse("a script the project does not declare is never invented", targets.any { it.command == "npm test" })
    }

    @Test
    fun vsCodeTasksWinAndCarryTheirOwnLabelAsEvidence() {
        val root = tmp.newFolder()
        val dir = File(root, ".vscode").apply { mkdirs() }
        File(dir, "tasks.json").writeText(
            "{\"version\":\"2.0.0\",\"tasks\":[" +
                "{\"label\":\"build all\",\"type\":\"shell\",\"command\":\"make all\",\"group\":\"build\"}," +
                "{\"label\":\"run tests\",\"type\":\"shell\",\"command\":\"make check\",\"group\":{\"kind\":\"test\"}}]}",
        )
        val targets = BuildTargets.detect(root)
        assertTrue(targets.any { it.command.contains("make all") && it.evidence.contains("build all") })
        assertTrue(targets.any { it.command.contains("make check") && it.evidence.contains("run tests") })
    }

    @Test
    fun aFolderThatDeclaresNothingProducesNoBlockAtAll() {
        val root = tmp.newFolder()
        assertEquals(0, BuildTargets.detect(root).size)
        assertEquals("no block for an empty folder", "", BuildTargets.block(root))
        assertEquals("no block with no project", "", BuildTargets.block(null))
    }

    @Test
    fun theBlockNamesTheCommandAndItsProof() {
        val root = tmp.newFolder()
        File(root, "Cargo.toml").writeText("[package]\nname=\"x\"\n")
        val block = BuildTargets.block(root)
        assertTrue(block.contains("cargo test"))
        assertTrue("the block says where it came from", block.contains("Cargo.toml"))
        assertTrue(block.contains("not guessed"))
    }

    @Test
    fun theSameCommandIsNotListedTwice() {
        val root = tmp.newFolder()
        File(root, "go.mod").writeText("module x\n")
        val targets = BuildTargets.detect(root)
        assertEquals(targets.size, targets.distinctBy { it.command }.size)
    }
}
