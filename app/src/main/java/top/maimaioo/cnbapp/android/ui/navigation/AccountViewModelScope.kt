package top.maimaioo.cnbapp.android.ui.navigation

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.MutableCreationExtras

/** 随 Activity 的 ViewModel 保留账号内业务状态；重建页面保留，切换账号立即销毁。 */
internal class AccountViewModelScope(app: Application) : AndroidViewModel(app) {
    private var generation: Long? = null
    private var owner: ViewModelStoreOwner? = null

    fun ownerFor(accountGeneration: Long): ViewModelStoreOwner {
        if (generation != accountGeneration) {
            owner?.viewModelStore?.clear()
            generation = accountGeneration
            owner = object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
                override val viewModelStore = ViewModelStore()
                override val defaultViewModelProviderFactory =
                    ViewModelProvider.AndroidViewModelFactory.getInstance(getApplication())
                override val defaultViewModelCreationExtras = MutableCreationExtras().apply {
                    this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] = getApplication()
                }
            }
        }
        return requireNotNull(owner)
    }

    override fun onCleared() {
        owner?.viewModelStore?.clear()
    }
}
