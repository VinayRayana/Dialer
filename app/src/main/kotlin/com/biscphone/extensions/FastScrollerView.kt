package com.biscphone.extensions

import androidx.recyclerview.widget.RecyclerView
import com.reddit.indicatorfastscroll.FastScrollItemIndicator
import com.reddit.indicatorfastscroll.FastScrollerView
import com.biscphone.R
import com.biscphone.commons.models.contacts.Contact

fun FastScrollerView.setupWithContacts(
    recyclerView: RecyclerView,
    contacts: List<Contact>,
    hasFavoritesHeader: Boolean = false,
) = setupWithRecyclerView(recyclerView, { position ->
    if (hasFavoritesHeader && position == 0) {
        FastScrollItemIndicator.Icon(R.drawable.ic_star_vector)
    } else {
        val contactIndex = if (hasFavoritesHeader) position - 1 else position
        val initialLetter = try {
            contacts[contactIndex].getFirstLetter()
        } catch (e: IndexOutOfBoundsException) {
            ""
        }
        FastScrollItemIndicator.Text(initialLetter)
    }
})
