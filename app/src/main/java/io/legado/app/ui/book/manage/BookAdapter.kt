package io.legado.app.ui.book.manage

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.data.entities.BookGroup
import io.legado.app.databinding.ItemArrangeBookBinding
import io.legado.app.domain.model.BookShelfItem
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.ui.widget.recycler.DragSelectTouchHelper
import io.legado.app.ui.widget.recycler.ItemTouchCallback
import java.util.Collections

/**
 * 书架管理页的列表适配器。
 *
 * ## 选择集合用 bookUrl 而不是整个条目
 *
 * [BookShelfItem] 是 25 字段的 data class，`equals` 比较全部字段。若选择集合存条目本身，
 * 拖拽排序改写 `order` 后（会产出新对象）集合查找就会失效。以 `bookUrl` 作键则不受影响
 * ——`bookUrl` 也是书籍的主键，天然唯一。
 */
class BookAdapter(context: Context, val callBack: CallBack) :
    RecyclerAdapter<BookShelfItem, ItemArrangeBookBinding>(context),

    ItemTouchCallback.Callback {
    val groupRequestCode = 12

    /** 已选中的书籍（按 bookUrl） */
    private val selectedUrls: HashSet<String> = hashSetOf()
    var actionItem: BookShelfItem? = null

    val selection: List<BookShelfItem>
        get() = getItems().filter { selectedUrls.contains(it.bookUrl) }

    override fun getViewBinding(parent: ViewGroup): ItemArrangeBookBinding {
        return ItemArrangeBookBinding.inflate(inflater, parent, false)
    }

    override fun convert(
        holder: ItemViewHolder,
        binding: ItemArrangeBookBinding,
        item: BookShelfItem,
        payloads: MutableList<Any>
    ) {
        binding.apply {
            root.setBackgroundColor(context.backgroundColor)
            ivCover.load(item, false)
            tvName.text = item.name
            tvAuthor.text = item.author
            tvAuthor.visibility = if (item.author.isEmpty()) View.GONE else View.VISIBLE
            tvGroupS.text = getGroupName(item.group)
            checkbox.isChecked = selectedUrls.contains(item.bookUrl)
            if (item.isLocal) {
                tvOrigin.setText(R.string.local_book)
            } else {
                tvOrigin.text = item.originName
            }
        }
    }

    override fun registerListener(holder: ItemViewHolder, binding: ItemArrangeBookBinding) {
        binding.apply {
            checkbox.setOnUserCheckedChangeListener { isChecked ->
                getItem(holder.layoutPosition)?.let {
                    if (isChecked) {
                        selectedUrls.add(it.bookUrl)
                    } else {
                        selectedUrls.remove(it.bookUrl)
                    }
                    callBack.upSelectCount()
                }
            }
            root.setOnClickListener {
                getItem(holder.layoutPosition)?.let {
                    checkbox.isChecked = !checkbox.isChecked
                    if (checkbox.isChecked) {
                        selectedUrls.add(it.bookUrl)
                    } else {
                        selectedUrls.remove(it.bookUrl)
                    }
                    callBack.upSelectCount()
                }
            }
            root.setOnLongClickListener {
                getItem(holder.layoutPosition)?.let {
                    callBack.onLongPress(holder.layoutPosition, it)
                }
                true
            }
            if (AppConfig.openBookInfoByClickTitle) {
                tvName.setOnClickListener {
                    getItem(holder.layoutPosition)?.let {
                        callBack.openBook(it)
                    }
                }
            }
            tvDelete.setOnClickListener {
                getItem(holder.layoutPosition)?.let {
                    callBack.deleteBook(it)
                }
            }
            tvGroup.setOnClickListener {
                getItem(holder.layoutPosition)?.let {
                    actionItem = it
                    callBack.selectGroup(groupRequestCode, it.group)
                }
            }
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun selectAll(selectAll: Boolean) {
        if (selectAll) {
            getItems().forEach {
                selectedUrls.add(it.bookUrl)
            }
        } else {
            selectedUrls.clear()
        }
        notifyDataSetChanged()
        callBack.upSelectCount()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun revertSelection() {
        getItems().forEach {
            if (selectedUrls.contains(it.bookUrl)) {
                selectedUrls.remove(it.bookUrl)
            } else {
                selectedUrls.add(it.bookUrl)
            }
        }
        notifyDataSetChanged()
        callBack.upSelectCount()
    }

    fun checkSelectedInterval() {
        val selectedPosition = linkedSetOf<Int>()
        getItems().forEachIndexed { index, it ->
            if (selectedUrls.contains(it.bookUrl)) {
                selectedPosition.add(index)
            }
        }
        val minPosition = Collections.min(selectedPosition)
        val maxPosition = Collections.max(selectedPosition)
        val itemCount = maxPosition - minPosition + 1
        for (i in minPosition..maxPosition) {
            getItem(i)?.let {
                selectedUrls.add(it.bookUrl)
            }
        }
        notifyItemRangeChanged(minPosition, itemCount, bundleOf(Pair("selected", null)))
        callBack.upSelectCount()
    }

    private fun getGroupList(groupId: Long): List<String> {
        val groupNames = arrayListOf<String>()
        callBack.groupList.forEach {
            if (it.groupId > 0 && it.groupId and groupId > 0) {
                groupNames.add(it.groupName)
            }
        }
        return groupNames
    }

    private fun getGroupName(groupId: Long): String {
        val groupNames = getGroupList(groupId)
        if (groupNames.isEmpty()) {
            return ""
        }
        return groupNames.joinToString(",")
    }

    private var isMoved = false

    /**
     * 拖拽交换。
     *
     * ## 为什么要 `orderOverrides`
     *
     * 原实现直接改内存实体的 `order` 字段（`Book` 是可变的）。现在条目是 data class，
     * `order` 是 `val`，只能产出新对象。而落库后 flow 会重新发射一份带正确 order 的
     * 列表覆盖进来——中间这段窗口（用户连续拖拽、新列表还没到）里，条目上的 order
     * 仍是旧值，再次拖拽就会算出错误的交换值。
     *
     * 所以用 [orderOverrides] 记下本次拖拽期间「某本书的新 order」，[effectiveOrders]
     * 读取时优先用它。新列表到达时（[onCurrentListChanged]）覆盖表被清空。
     */
    override fun swap(srcPosition: Int, targetPosition: Int): Boolean {
        val items = getItems()
        val source = items.getOrNull(srcPosition) ?: return false
        val target = items.getOrNull(targetPosition) ?: return false

        val orders = effectiveOrders(items)
        val newOrders = if (orders[srcPosition] == orders[targetPosition]) {
            // 相邻项的 order 相同（或全为默认值）时整表重排，保证顺序稳定
            items.indices.map { it + 1 }
        } else {
            orders.toMutableList().apply {
                val tmp = this[srcPosition]
                this[srcPosition] = this[targetPosition]
                this[targetPosition] = tmp
            }
        }
        pendingOrders = items.mapIndexed { index, item -> item.bookUrl to newOrders[index] }
        items.forEachIndexed { index, item ->
            orderOverrides[item.bookUrl] = newOrders[index]
        }

        swapItem(srcPosition, targetPosition)
        isMoved = true
        return true
    }

    /** 本次拖拽期间「bookUrl → 新 order」，新列表到达时清空 */
    private val orderOverrides = hashMapOf<String, Int>()

    /** 拖拽产生的待落库顺序（bookUrl → order），在 [onClearView] 时提交 */
    private var pendingOrders: List<Pair<String, Int>> = emptyList()

    /** 取当前生效的 order 列表：优先用拖拽产生的覆盖值 */
    private fun effectiveOrders(items: List<BookShelfItem>): List<Int> =
        items.map { orderOverrides[it.bookUrl] ?: it.order }

    override fun onClearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        if (isMoved) {
            // 不在回调里 setItems：项目里其余 onClearView 实现都不触发重排，
            // 在拖拽回调里 notifyDataSetChanged 有触发 "computing a layout" 的风险。
            // 落库后 flow 重新发射的列表会带来正确的 order，届时覆盖表清空。
            val orders = pendingOrders
            if (orders.isNotEmpty()) {
                callBack.updateOrders(orders)
            }
        }
        isMoved = false
        pendingOrders = emptyList()
    }

    override fun onCurrentListChanged() {
        // 新列表已带数据库里的正确 order，本次拖拽期间的覆盖值失效
        orderOverrides.clear()
        callBack.upSelectCount()
    }

    val dragSelectCallback: DragSelectTouchHelper.Callback =
        object : DragSelectTouchHelper.AdvanceCallback<BookShelfItem>(Mode.ToggleAndReverse) {
            override fun currentSelectedId(): MutableSet<BookShelfItem> {
                // 拖选框架需要一个 Set<BookShelfItem>，但选择状态的唯一真相是 selectedUrls。
                // 这里返回一个只读视图，写入仍由 updateSelectState 归一到 selectedUrls。
                return selection.toMutableSet()
            }

            override fun getItemId(position: Int): BookShelfItem {
                return getItem(position)!!
            }

            override fun updateSelectState(position: Int, isSelected: Boolean): Boolean {
                getItem(position)?.let {
                    if (isSelected) {
                        selectedUrls.add(it.bookUrl)
                    } else {
                        selectedUrls.remove(it.bookUrl)
                    }
                    notifyItemChanged(position, bundleOf(Pair("selected", null)))
                    callBack.upSelectCount()
                    return true
                }
                return false
            }
        }

    interface CallBack {
        val groupList: List<BookGroup>

        fun upSelectCount()

        /** 拖拽排序的结果：bookUrl → order */
        fun updateOrders(orders: List<Pair<String, Int>>)

        fun deleteBook(book: BookShelfItem)

        fun selectGroup(requestCode: Int, groupId: Long)

        fun openBook(book: BookShelfItem)

        fun onLongPress(position: Int, book: BookShelfItem)
    }
}
