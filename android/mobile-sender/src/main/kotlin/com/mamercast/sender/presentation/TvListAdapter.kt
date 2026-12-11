package com.mamercast.sender.presentation

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.mamercast.sender.R
import com.mamercast.sender.domain.model.DiscoveredTv

class TvListAdapter(
    private val onClick: (DiscoveredTv) -> Unit,
) : RecyclerView.Adapter<TvListAdapter.Holder>() {

    private var items: List<DiscoveredTv> = emptyList()
    private var activeTargetName: String? = null
    private var isSessionActive: Boolean = false
    private var lastClickTimeMs: Long = 0L

    fun submitList(newItems: List<DiscoveredTv>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun setSessionState(activeTarget: String?, active: Boolean) {
        if (activeTargetName == activeTarget && isSessionActive == active) return
        activeTargetName = activeTarget
        isSessionActive = active
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_tv, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.name.text = item.serviceName
        holder.address.text = "${item.host}:${item.port}"

        val isConnectedItem = isSessionActive &&
            (item.serviceName == activeTargetName || "${item.host}:${item.port}" == activeTargetName)

        if (isSessionActive) {
            holder.itemView.isEnabled = false
            holder.itemView.isClickable = false
            holder.itemView.setOnClickListener(null)
            holder.chevron.visibility = View.GONE

            if (isConnectedItem) {
                holder.itemView.alpha = 0.78f
                holder.badge.text = "Connected"
                holder.badge.setBackgroundResource(R.drawable.bg_pill_cyan)
                holder.badge.setTextColor(Color.parseColor("#00CEC9"))
            } else {
                holder.itemView.alpha = 0.42f
                holder.badge.text = "Ready"
                holder.badge.setBackgroundResource(R.drawable.bg_pill_ready)
                holder.badge.setTextColor(Color.parseColor("#00B894"))
            }
        } else {
            holder.itemView.isEnabled = true
            holder.itemView.isClickable = true
            holder.itemView.alpha = 1.0f
            holder.chevron.visibility = View.VISIBLE
            holder.badge.text = "Ready"
            holder.badge.setBackgroundResource(R.drawable.bg_pill_ready)
            holder.badge.setTextColor(Color.parseColor("#00B894"))
            holder.itemView.setOnClickListener {
                val now = System.currentTimeMillis()
                if (now - lastClickTimeMs < CLICK_DEBOUNCE_MS) return@setOnClickListener
                lastClickTimeMs = now
                onClick(item)
            }
        }
    }

    override fun getItemCount(): Int = items.size

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.tvItemName)
        val address: TextView = view.findViewById(R.id.tvItemAddress)
        val badge: TextView = view.findViewById(R.id.tvItemBadge)
        val chevron: ImageView = view.findViewById(R.id.ivItemChevron)
    }

    companion object {
        private const val CLICK_DEBOUNCE_MS = 1_000L
    }
}
