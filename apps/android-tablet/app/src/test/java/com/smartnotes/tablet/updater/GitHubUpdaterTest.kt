package com.smartnotes.tablet.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdaterTest {

    @Test
    fun comparesSemanticVersionsCorrectly() {
        assertTrue(GitHubUpdater.compareSemVer("0.4.1", "0.4.0") > 0)
        assertTrue(GitHubUpdater.compareSemVer("v1.0.0", "0.9.9") > 0)
        assertTrue(GitHubUpdater.compareSemVer("0.4.0", "0.4.0") == 0)
        assertTrue(GitHubUpdater.compareSemVer("v0.4.0-beta1", "0.3.9") > 0)
        assertTrue(GitHubUpdater.compareSemVer("0.3.0", "0.4.0") < 0)
    }

    @Test
    fun selectsGithubFlavorApkFirst() {
        val assets = listOf(
            GitHubReleaseAsset("notes.txt", "https://example.com/notes.txt", 100L),
            GitHubReleaseAsset("SmartNotes-v0.4.1-play.apk", "https://example.com/play.apk", 12_000_000L),
            GitHubReleaseAsset("SmartNotes-v0.4.1-github.apk", "https://example.com/github.apk", 12_500_000L),
        )
        val picked = GitHubUpdater.selectBestApkAsset(assets)
        assertEquals("SmartNotes-v0.4.1-github.apk", picked?.name)

        assertNull(GitHubUpdater.selectBestApkAsset(listOf(GitHubReleaseAsset("checksums.txt", "https://example.com/c", 10L))))
    }
}
