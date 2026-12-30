package com.biscphone.adapters

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.biscphone.R
import com.biscphone.activities.SimpleActivity
import com.biscphone.commons.extensions.getProperTextColor
import com.biscphone.commons.helpers.SimpleContactsHelper
import com.biscphone.commons.models.contacts.Contact
import com.biscphone.databinding.ItemFavoriteAvatarBinding
import com.biscphone.databinding.ItemFavoritesSectionHeaderBinding

class FavoritesHeaderAdapter(
    private val activity: SimpleActivity,
    private val onFavoriteClick: (Contact) -> Unit,
    private val onFavoriteLongClick: (Contact) -> Unit,
) : RecyclerView.Adapter<FavoritesHeaderAdapter.SectionViewHolder>() {

    private var favorites: List<Contact> = emptyList()
    private var visible: Boolean = true
    private var textColor: Int = activity.getProperTextColor()
    private val simpleContactsHelper = SimpleContactsHelper(activity)
    private val stripAdapter = FavoritesStripAdapter()

    val isShowing: Boolean
        get() = visible && favorites.isNotEmpty()

    @SuppressLint("NotifyDataSetChanged")
    fun updateFavorites(newFavorites: List<Contact>, isVisible: Boolean = true) {
        val wasShowing = isShowing
        favorites = newFavorites
        visible = isVisible
        val nowShowing = isShowing
        stripAdapter.submit(favorites)

        when {
            !wasShowing && nowShowing -> notifyItemInserted(0)
            wasShowing && !nowShowing -> notifyItemRemoved(0)
            wasShowing && nowShowing -> notifyItemChanged(0)
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateTextColor(newColor: Int) {
        textColor = newColor
        stripAdapter.notifyDataSetChanged()
        if (isShowing) {
            notifyItemChanged(0)
        }
    }

    override fun getItemCount(): Int = if (isShowing) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SectionViewHolder {
        val binding = ItemFavoritesSectionHeaderBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        binding.favoritesStripList.apply {
            layoutManager = LinearLayoutManager(parent.context, LinearLayoutManager.HORIZONTAL, false)
            adapter = stripAdapter
        }
        return SectionViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SectionViewHolder, position: Int) {
        holder.binding.favoritesSectionLabel.setTextColor(textColor)
        holder.binding.contactsSectionLabel.setTextColor(textColor)
    }

    class SectionViewHolder(val binding: ItemFavoritesSectionHeaderBinding) :
        RecyclerView.ViewHolder(binding.root)

    private inner class FavoritesStripAdapter :
        RecyclerView.Adapter<FavoritesStripAdapter.AvatarViewHolder>() {

        private var items: List<Contact> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(newItems: List<Contact>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AvatarViewHolder {
            val binding = ItemFavoriteAvatarBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return AvatarViewHolder(binding)
        }

        override fun onBindViewHolder(holder: AvatarViewHolder, position: Int) {
            val contact = items[position]
            val fullName = contact.getNameToDisplay()
            val shortName = fullName.substringBefore(" ").ifEmpty { fullName }

            holder.binding.favoriteName.apply {
                text = shortName
                setTextColor(textColor)
            }

            simpleContactsHelper.loadContactImage(
                path = contact.photoUri,
                imageView = holder.binding.favoriteAvatar,
                placeholderName = fullName
            )

            holder.binding.favoriteItemHolder.setOnClickListener {
                onFavoriteClick(contact)
            }
            holder.binding.favoriteItemHolder.setOnLongClickListener {
                onFavoriteLongClick(contact)
                true
            }
        }

        inner class AvatarViewHolder(val binding: ItemFavoriteAvatarBinding) :
            RecyclerView.ViewHolder(binding.root)
    }
}
