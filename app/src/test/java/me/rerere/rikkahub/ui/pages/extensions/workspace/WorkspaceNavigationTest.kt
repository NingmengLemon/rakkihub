package me.rerere.rikkahub.ui.pages.extensions.workspace

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.rerere.workspace.WorkspaceFileEntry
import me.rerere.workspace.WorkspaceLayout
import me.rerere.workspace.WorkspaceStorageArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceNavigationTest {
    private val localLayout = WorkspaceLayout(
        workspaceDir = "/workspace",
        writableRoots = listOf("/workspace", "/tmp"),
    )

    private val sshSubdirLayout = WorkspaceLayout(
        workspaceDir = "/home/ubuntu/repo",
        writableRoots = listOf("/"),
    )

    private val sshRootLayout = WorkspaceLayout(
        workspaceDir = "/",
        writableRoots = listOf("/"),
    )

    @Test
    fun resolveLocalFilesAndRootfsTargets() {
        val nested = resolveWorkspaceFileTargets("/workspace/src/app/Main.kt", localLayout)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.FILES, "src/app/Main.kt"), nested?.file)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.FILES, "src/app"), nested?.parentDirectory)

        val topLevel = resolveWorkspaceFileTargets("/workspace/README.md", localLayout)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.FILES, "README.md"), topLevel?.file)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.FILES, ""), topLevel?.parentDirectory)

        val rootfs = resolveWorkspaceFileTargets("/etc/hosts", localLayout)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.LINUX, "etc/hosts"), rootfs?.file)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.LINUX, "etc"), rootfs?.parentDirectory)

        val rootfsTopLevel = resolveWorkspaceFileTargets("/init.sh", localLayout)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.LINUX, "init.sh"), rootfsTopLevel?.file)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.LINUX, ""), rootfsTopLevel?.parentDirectory)
    }

    @Test
    fun resolveNormalizesTraversalAndSeparators() {
        val normalized = resolveWorkspaceFileTargets("/workspace/a/b/../c//Main.kt", localLayout)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.FILES, "a/c/Main.kt"), normalized?.file)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.FILES, "a/c"), normalized?.parentDirectory)

        val escapedToRootfs = resolveWorkspaceFileTargets("/workspace/../etc/profile", localLayout)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.LINUX, "etc/profile"), escapedToRootfs?.file)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.LINUX, "etc"), escapedToRootfs?.parentDirectory)

        val workspaceRootOnly = resolveWorkspaceFileTargets("/workspace", localLayout)
        assertNull(workspaceRootOnly?.file)
        assertEquals(WorkspaceLocation.ROOT, workspaceRootOnly?.parentDirectory)

        val systemRootOnly = resolveWorkspaceFileTargets("/", localLayout)
        assertNull(systemRootOnly?.file)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.LINUX, ""), systemRootOnly?.parentDirectory)
    }

    @Test
    fun resolveSshSubdirAndRootLayouts() {
        val inside = resolveWorkspaceFileTargets("/home/ubuntu/repo/app/build.gradle.kts", sshSubdirLayout)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.FILES, "app/build.gradle.kts"), inside?.file)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.FILES, "app"), inside?.parentDirectory)

        // Must not false-match sibling directory sharing string prefix
        val sibling = resolveWorkspaceFileTargets("/home/ubuntu/repo-other/notes.txt", sshSubdirLayout)
        assertEquals(
            WorkspaceLocation(WorkspaceStorageArea.LINUX, "home/ubuntu/repo-other/notes.txt"),
            sibling?.file,
        )
        assertEquals(
            WorkspaceLocation(WorkspaceStorageArea.LINUX, "home/ubuntu/repo-other"),
            sibling?.parentDirectory,
        )

        val outside = resolveWorkspaceFileTargets("/var/log/app.log", sshSubdirLayout)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.LINUX, "var/log/app.log"), outside?.file)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.LINUX, "var/log"), outside?.parentDirectory)

        val sshRoot = resolveWorkspaceFileTargets("/etc/nginx/nginx.conf", sshRootLayout)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.FILES, "etc/nginx/nginx.conf"), sshRoot?.file)
        assertEquals(WorkspaceLocation(WorkspaceStorageArea.FILES, "etc/nginx"), sshRoot?.parentDirectory)
    }

    @Test
    fun resolveDirectorySupportsAbsoluteRelativeAndFallbacks() {
        assertEquals(
            WorkspaceLocation(WorkspaceStorageArea.FILES, "src/ui"),
            resolveWorkspaceDirectoryLocation("/workspace/src/ui", localLayout),
        )
        assertEquals(
            WorkspaceLocation(WorkspaceStorageArea.FILES, "src/ui"),
            resolveWorkspaceDirectoryLocation("src/ui/", localLayout),
        )
        assertEquals(
            WorkspaceLocation(WorkspaceStorageArea.LINUX, "etc"),
            resolveWorkspaceDirectoryLocation("../etc", localLayout),
        )
        assertEquals(
            WorkspaceLocation(WorkspaceStorageArea.FILES, "sub"),
            resolveWorkspaceDirectoryLocation("/home/ubuntu/repo/sub", sshSubdirLayout),
        )
        assertEquals(WorkspaceLocation.ROOT, resolveWorkspaceDirectoryLocation(null, localLayout))
        assertEquals(WorkspaceLocation.ROOT, resolveWorkspaceDirectoryLocation("  ", localLayout))
        assertEquals(WorkspaceLocation.ROOT, resolveWorkspaceDirectoryLocation("/workspace/a\u0000b", localLayout))
        assertEquals(WorkspaceLocation.ROOT, resolveWorkspaceDirectoryLocation("/workspace/src", null))
        assertNull(resolveWorkspaceFileTargets("relative/file.txt", localLayout))
        assertNull(resolveWorkspaceFileTargets("/workspace/file.txt", null))
    }

    @Test
    fun resolveInitialLocationRespectsExplicitArea() {
        assertEquals(
            WorkspaceLocation(WorkspaceStorageArea.LINUX, "etc/nginx"),
            resolveInitialWorkspaceLocation(
                WorkspaceInitialLocation(area = WorkspaceStorageArea.LINUX, path = "/etc/./nginx/"),
                layout = null,
            ),
        )
        assertEquals(
            WorkspaceLocation(WorkspaceStorageArea.FILES, "app"),
            resolveInitialWorkspaceLocation(
                WorkspaceInitialLocation(area = null, path = "/home/ubuntu/repo/app"),
                layout = sshSubdirLayout,
            ),
        )
        assertEquals(
            WorkspaceLocation.ROOT,
            resolveInitialWorkspaceLocation(null, localLayout),
        )
    }

    @Test
    fun rasterImageDetectionExcludesSvgAndTextFiles() {
        assertTrue(isWorkspaceRasterImagePath("/workspace/chart.png"))
        assertTrue(isWorkspaceRasterImagePath("/workspace/PHOTO.JPG"))
        assertTrue(isWorkspaceRasterImagePath("/workspace/icon.webp"))
        assertFalse(isWorkspaceRasterImagePath("/workspace/diagram.svg"))
        assertFalse(isWorkspaceRasterImagePath("/workspace/Main.kt"))
        assertFalse(isWorkspaceRasterImagePath("/workspace/Makefile"))
    }

    @Test
    fun loadEntriesWithFallbackFallsBackToRootWhenInitialSubdirMissing() = runBlocking {
        val rootEntries = listOf(
            WorkspaceFileEntry(
                path = "README.md",
                name = "README.md",
                isDirectory = false,
                sizeBytes = 12,
                updatedAt = 1L
            ),
        )
        val calls = mutableListOf<Pair<WorkspaceStorageArea, String>>()
        val (location, entries) = loadWorkspaceEntriesWithFallback(
            target = WorkspaceLocation(WorkspaceStorageArea.FILES, "deleted/subdir"),
            allowFallbackToRoot = true,
        ) { area, path ->
            calls += area to path
            if (path.isNotEmpty()) throw IllegalArgumentException("Path does not exist: $path")
            rootEntries
        }

        assertEquals(
            listOf(
                WorkspaceStorageArea.FILES to "deleted/subdir",
                WorkspaceStorageArea.FILES to "",
            ),
            calls,
        )
        assertEquals(WorkspaceLocation.ROOT, location)
        assertEquals(rootEntries, entries)
    }

    @Test
    fun loadEntriesWithFallbackDoesNotSwallowCancellationOrNormalRefreshError() = runBlocking {
        var cancelled = false
        try {
            loadWorkspaceEntriesWithFallback(
                target = WorkspaceLocation(WorkspaceStorageArea.FILES, "sub"),
                allowFallbackToRoot = true,
            ) { _, _ ->
                throw CancellationException("cancelled")
            }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)

        var calls = 0
        var threw = false
        try {
            loadWorkspaceEntriesWithFallback(
                target = WorkspaceLocation(WorkspaceStorageArea.FILES, "sub"),
                allowFallbackToRoot = false,
            ) { _, _ ->
                calls++
                throw IllegalStateException("ssh offline")
            }
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertEquals(1, calls)
    }
}
