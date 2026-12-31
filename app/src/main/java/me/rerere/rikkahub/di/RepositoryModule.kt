package me.rerere.rikkahub.di

import android.content.Context
import androidx.core.net.toUri
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.files.AttachmentCleaner
import me.rerere.rikkahub.data.files.ChatDraftStore
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.LiveAttachmentReferences
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.data.repository.FileDerivationRepository
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.GenMediaRepository
import me.rerere.rikkahub.data.repository.MediaCreationRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.TranslationHistoryRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.service.ChatErrorStore
import me.rerere.rikkahub.service.MessageQueueStore
import me.rerere.workspace.ProotShellRunner
import me.rerere.workspace.RootfsInstaller
import me.rerere.workspace.WorkspaceBindMount
import me.rerere.workspace.WorkspaceManager
import me.rerere.workspace.ssh.SshConnectionPool
import org.koin.dsl.module
import org.koin.dsl.onClose
import java.io.File

val repositoryModule = module {
    single {
        val context: Context = get()
        ConversationRepository(
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            attachmentFilesDirUri = context.filesDir.toUri().toString().trimEnd('/'),
        )
    }

    single {
        FolderRepository(get(), get())
    }

    single {
        MemoryRepository(get())
    }

    single {
        TranslationHistoryRepository(get())
    }

    single {
        GenMediaRepository(get())
    }

    single {
        MediaCreationRepository(context = get(), database = get(), dao = get(), json = get())
    }

    single {
        FilesRepository(get())
    }

    single {
        FileDerivationRepository(get())
    }

    single {
        val context: Context = get()
        ChatDraftStore(
            directory = File(context.noBackupFilesDir, "chat-drafts"),
            json = get(),
        )
    }

    single {
        val context: Context = get()
        MessageQueueStore(
            directory = File(context.noBackupFilesDir, "message-queues"),
            json = get(),
        )
    }

    single {
        val context: Context = get()
        ChatErrorStore(
            file = File(context.noBackupFilesDir, "chat-errors.json"),
            json = get(),
        )
    }

    single {
        LiveAttachmentReferences()
    }

    single {
        AttachmentCleaner(
            context = get(),
            filesRepository = get(),
            conversationRepository = get(),
            settingsStore = get(),
            draftStore = get(),
            messageQueueStore = get(),
            chatService = get(),
            liveReferences = get(),
        )
    }

    single {
        FavoriteRepository(get())
    }

    single {
        val context: Context = get()
        WorkspaceManager(
            baseDir = File(context.filesDir, WorkspaceManager.BASE_DIR_NAME),
            shellRunner = ProotShellRunner(
                nativeLibraryDir = File(context.applicationInfo.nativeLibraryDir),
            ),
            // 同一份挂载表同时用于 PRoot 的 -b 参数 (命令执行与终端)、文件工具的路径解析和写入审批, 避免多处漂移
            bindMounts = listOf(
                WorkspaceBindMount(
                    source = File(context.filesDir, FileFolders.SKILLS).apply { mkdirs() },
                    target = "/skills",
                    writable = true,
                ),
                WorkspaceBindMount(
                    source = File(context.filesDir, FileFolders.BUILTIN_SKILLS).apply { mkdirs() },
                    target = "/builtin_skills",
                ),
                WorkspaceBindMount(
                    source = File(context.filesDir, FileFolders.TOOL_OUTPUTS).apply { mkdirs() },
                    target = "/tool_outputs",
                ),
                WorkspaceBindMount(
                    source = File(context.filesDir, FileFolders.UPLOAD).apply { mkdirs() },
                    target = "/upload",
                ),
            ),
        )
    }

    single {
        RootfsInstaller(get())
    }

    single {
        SshConnectionPool()
    } onClose { it?.close() }

    single {
        WorkspaceRepository(
            dao = get(),
            manager = get(),
            rootfsInstaller = get(),
            settingsStore = get(),
            sshPool = get(),
            withRootfsTeardown = { workspaceId, block ->
                get<McpManager>().withWorkspaceTeardown(workspaceId, block)
            },
        )
    }

    single {
        FilesManager(get(), get(), get())
    }

    single {
        SkillManager(get(), get())
    }
}
