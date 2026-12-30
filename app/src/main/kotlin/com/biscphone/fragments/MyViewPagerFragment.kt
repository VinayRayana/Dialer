package com.biscphone.fragments

import android.content.Context
import android.util.AttributeSet
import android.widget.RelativeLayout
import androidx.recyclerview.widget.ConcatAdapter
import com.biscphone.commons.adapters.MyRecyclerViewAdapter
import com.biscphone.commons.extensions.getProperPrimaryColor
import com.biscphone.commons.extensions.getProperTextColor
import com.biscphone.commons.extensions.getTextSize
import com.biscphone.commons.helpers.SORT_BY_FIRST_NAME
import com.biscphone.commons.helpers.SORT_BY_SURNAME
import com.biscphone.commons.views.MyRecyclerView
import com.biscphone.activities.MainActivity
import com.biscphone.activities.SimpleActivity
import com.biscphone.adapters.ContactsAdapter
import com.biscphone.adapters.RecentCallsAdapter
import com.biscphone.databinding.FragmentLettersLayoutBinding
import com.biscphone.databinding.FragmentRecentsBinding
import com.biscphone.extensions.config
import com.biscphone.helpers.Config

abstract class MyViewPagerFragment<BINDING : MyViewPagerFragment.InnerBinding>(context: Context, attributeSet: AttributeSet) :
    RelativeLayout(context, attributeSet) {
    protected var activity: SimpleActivity? = null
    protected lateinit var innerBinding: BINDING
    private lateinit var config: Config

    fun setupFragment(activity: SimpleActivity) {
        config = activity.config
        if (this.activity == null) {
            this.activity = activity

            setupFragment()
            setupColors(activity.getProperTextColor(), activity.getProperPrimaryColor(), activity.getProperPrimaryColor())
        }
    }

    private fun findContactsAdapter(): ContactsAdapter? {
        val adapter = innerBinding.fragmentList?.adapter
        return (adapter as? ContactsAdapter)
            ?: (adapter as? ConcatAdapter)?.adapters?.filterIsInstance<ContactsAdapter>()?.firstOrNull()
    }

    fun startNameWithSurnameChanged(startNameWithSurname: Boolean) {
        if (this !is RecentsFragment) {
            findContactsAdapter()?.apply {
                config.sorting = if (startNameWithSurname) SORT_BY_SURNAME else SORT_BY_FIRST_NAME
                (this@MyViewPagerFragment.activity!! as MainActivity).refreshFragments()
            }
        }
    }

    fun finishActMode() {
        findContactsAdapter()?.finishActMode()
        (innerBinding.fragmentList?.adapter as? MyRecyclerViewAdapter)?.finishActMode()
        (innerBinding.recentsList?.adapter as? MyRecyclerViewAdapter)?.finishActMode()
    }

    fun fontSizeChanged() {
        if (this is RecentsFragment) {
            (innerBinding.recentsList.adapter as? RecentCallsAdapter)?.apply {
                fontSize = activity.getTextSize()
                notifyDataSetChanged()
            }
        } else {
            findContactsAdapter()?.apply {
                fontSize = activity.getTextSize()
                notifyDataSetChanged()
            }
        }
    }

    abstract fun setupFragment()

    abstract fun setupColors(textColor: Int, primaryColor: Int, properPrimaryColor: Int)

    abstract fun onSearchClosed()

    abstract fun onSearchQueryChanged(text: String)

    interface InnerBinding {
        val fragmentList: MyRecyclerView?
        val recentsList: MyRecyclerView?
    }

    class LettersInnerBinding(val binding: FragmentLettersLayoutBinding) : InnerBinding {
        override val fragmentList: MyRecyclerView = binding.fragmentList
        override val recentsList = null
    }

    class RecentsInnerBinding(val binding: FragmentRecentsBinding) : InnerBinding {
        override val fragmentList = null
        override val recentsList = binding.recentsList
    }
}
