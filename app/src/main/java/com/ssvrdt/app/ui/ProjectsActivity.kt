package com.ssvrdt.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ssvrdt.app.databinding.ActivityProjectsBinding
import com.ssvrdt.app.databinding.ItemProjectBinding
import com.ssvrdt.app.model.SavedProject
import com.ssvrdt.app.storage.ProjectStorage
import java.text.DateFormat
import java.util.Date

class ProjectsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProjectsBinding
    private lateinit var storage: ProjectStorage

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProjectsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        storage = ProjectStorage(this)

        binding.btnBackProjects.setOnClickListener { finish() }
        binding.rvProjects.layoutManager = LinearLayoutManager(this)
        refreshList()
    }

    private fun refreshList() {
        val projects = storage.listProjects()
        binding.tvEmptyProjects.visibility = if (projects.isEmpty()) View.VISIBLE else View.GONE
        binding.rvProjects.adapter = ProjectAdapter(
            projects,
            onLoad = { proj ->
                val intent = Intent(this, ArWorkspaceActivity::class.java).apply {
                    putExtra(ArWorkspaceActivity.EXTRA_PROJECT_ID, proj.id)
                }
                startActivity(intent)
                finish()
            },
            onDelete = { proj ->
                storage.deleteProject(proj.id)
                refreshList()
            }
        )
    }

    private class ProjectAdapter(
        private val items: List<SavedProject>,
        private val onLoad: (SavedProject) -> Unit,
        private val onDelete: (SavedProject) -> Unit
    ) : RecyclerView.Adapter<ProjectAdapter.VH>() {

        class VH(val binding: ItemProjectBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemProjectBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.binding.tvProjectName.text = item.name
            val dateStr = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(item.updatedAt))
            holder.binding.tvProjectMeta.text = "${item.objects.size} • $dateStr"
            holder.binding.btnLoadProject.setOnClickListener { onLoad(item) }
            holder.binding.btnDeleteProject.setOnClickListener { onDelete(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}
