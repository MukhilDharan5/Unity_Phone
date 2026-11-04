package org.unityconnect.phone.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.unityconnect.phone.phone
import org.unityconnect.phone.core.*

data class ListState<T>(val items: List<T> = emptyList(), val next: Int? = null, val loading: Boolean = true, val error: String? = null)
@OptIn(kotlinx.coroutines.FlowPreview::class,kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PhoneViewModel(app: Application) : AndroidViewModel(app) {
    val phone=app.phone
    val query=MutableStateFlow("")
    val favorites=MutableStateFlow(false)
    val letter=MutableStateFlow<String?>(null)
    val missed=MutableStateFlow(false)
    val contacts=MutableStateFlow(ListState<ContactSummary>())
    val history=MutableStateFlow(ListState<RecentCall>())
    val message=MutableStateFlow<String?>(null)
    val visible=MutableStateFlow(false)
    private var contactsJob: Job?=null
    private var historyJob: Job?=null
    private var moreContacts: Job?=null
    private var moreHistory: Job?=null
    init {
        viewModelScope.launch { combine(query.debounce(200),favorites,letter) { _,_,_->Unit }.collect { refreshContacts() } }
        viewModelScope.launch { missed.collect { refreshHistory() } }
        viewModelScope.launch { visible.flatMapLatest { if(it) phone.contacts.changes else emptyFlow() }.collect { refreshContacts() } }
        viewModelScope.launch { visible.flatMapLatest { if(it) phone.history.changes else emptyFlow() }.collect { refreshHistory() } }
    }
    fun refresh() { refreshContacts(); refreshHistory() }
    private fun refreshContacts() {
        contactsJob?.cancel(); moreContacts?.cancel()
        contactsJob=viewModelScope.launch {
            contacts.value=contacts.value.copy(loading=true,error=null)
            try { val p=phone.contacts.list(query.value,favorites.value,letter=letter.value); contacts.value=ListState(p.items,p.next,false) }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { contacts.value=ListState(loading=false,error=e.message ?: "Contacts unavailable") }
        }
    }
    private fun refreshHistory() {
        historyJob?.cancel(); moreHistory?.cancel()
        historyJob=viewModelScope.launch {
            history.value=history.value.copy(loading=true,error=null)
            try { val p=phone.history.list(missed.value); history.value=ListState(p.items,p.next,false) }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { history.value=ListState(loading=false,error=e.message ?: "History unavailable") }
        }
    }
    fun moreContacts() {
        val offset=contacts.value.next ?: return
        if(moreContacts?.isActive==true || contactsJob?.isActive==true) return
        moreContacts=viewModelScope.launch { attempt {
            val p=phone.contacts.list(query.value,favorites.value,offset,letter=letter.value)
            contacts.value=ListState((contacts.value.items+p.items).distinctBy { it.id },p.next,false)
        } }
    }
    fun moreHistory() {
        val offset=history.value.next ?: return
        if(moreHistory?.isActive==true || historyJob?.isActive==true) return
        moreHistory=viewModelScope.launch { attempt {
            val p=phone.history.list(missed.value,offset)
            history.value=ListState((history.value.items+p.items).distinctBy { it.id },p.next,false)
        } }
    }
    suspend fun attempt(block: suspend ()->Unit) { try { block() } catch(e: CancellationException) { throw e } catch(e: Exception) { message.value=e.message ?: "Action failed" } }
    fun action(block: suspend ()->Unit) { viewModelScope.launch { attempt(block) } }
}
