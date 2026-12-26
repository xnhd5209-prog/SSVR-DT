package com.ssvrdt.app.storage

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.ssvrdt.app.model.SavedProject
import java.io.File

class ProjectStorage(context: Context) {

    private val projectsDir = File(context.filesDir, "projects").apply { mkdirs() }
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    fun saveProject(project: SavedProject): Boolean {
        return try {
            project.updatedAt = System.currentTimeMillis()
            val file = File(projectsDir, "${project.id}.json")
            file.writeText(gson.toJson(project))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun listProjects(): List<SavedProject> {
        val files = projectsDir.listFiles { _, name -> name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { file ->
            try {
                gson.fromJson(file.readText(), SavedProject::class.java)
            } catch (_: Exception) {
                null
            }
        }.sortedByDescending { it.updatedAt }
    }

    fun loadProject(projectId: String): SavedProject? {
        val file = File(projectsDir, "$projectId.json")
        if (!file.exists()) return null
        return try {
            gson.fromJson(file.readText(), SavedProject::class.java)
        } catch (_: Exception) {
            null
        }
    }

    fun deleteProject(projectId: String): Boolean {
        val file = File(projectsDir, "$projectId.json")
        return file.exists() && file.delete()
    }
}
