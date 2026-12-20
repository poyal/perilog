@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.poyal.perilog.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.Serializable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyal.perilog.widget.WidgetOpenRequest
import com.poyal.perilog.widget.WidgetTarget
import com.poyal.perilog.data.Snapshot
import com.poyal.perilog.data.Treatment
import com.poyal.perilog.domain.dailyProgress
import com.poyal.perilog.domain.validDwellTime

@Serializable
private data class TreatmentExit(val kind:String="",val route:String="",val widget:WidgetTarget?=null,
    val date:String="",val recordId:String?=null)

@Serializable
private data class TreatmentDateChoice(val date:String="",val records:List<Treatment> = emptyList())

@Composable fun JournalApp(vm:JournalViewModel=viewModel(), unlocked:Boolean=true,
    widgetRequest:WidgetOpenRequest?=null,onWidgetHandled:()->Unit={}) {
    val updates = vm.app.updates
    val updateState by updates.state.collectAsStateWithLifecycle()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val s by vm.state.collectAsStateWithLifecycle()
    val ready by vm.ready.collectAsStateWithLifecycle()
    androidx.activity.compose.ReportDrawnWhen { ready || !unlocked }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val currentEditor by vm.editor.collectAsStateWithLifecycle()
    val date by vm.calendarDay.collectAsStateWithLifecycle()
    val now by vm.localNow.collectAsStateWithLifecycle()
    val screenState=rememberSaveableStateHolder()
    val focus=androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var stack by rememberSaveable{mutableStateOf(listOf("home"))}
    var tab by rememberSaveable{mutableStateOf("home")}
    var editingId by rememberSaveable{mutableStateOf<String?>(null)}
    var pendingExit by rememberJsonState("treatment-exit"){TreatmentExit()}
    var dateChoice by rememberJsonState("treatment-date-choice"){TreatmentDateChoice()}
    val scope=rememberCoroutineScope()
    LaunchedEffect(ready, unlocked) { if (ready && unlocked) updates.startSession() }
    DisposableEffect(lifecycle) {
        val observer=androidx.lifecycle.LifecycleEventObserver{_,event->
            if(event==androidx.lifecycle.Lifecycle.Event.ON_RESUME)vm.refreshClock()
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose{lifecycle.lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(lifecycle, unlocked) {
        if (unlocked) lifecycle.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                updates.refreshDownload()
                kotlinx.coroutines.delay(1000)
            }
        }
    }
    val route=stack.last()
    val rootTabs=listOf("home","records","stats","stock")
    val editing=route.contains('/')
    val management=editing || route in listOf("appointments","departments","careTemplates","contacts","stockHistory","receipts","recordTable","requests","guide","widgets","settings","about","updates")
    val snackbar=remember{SnackbarHostState()}
    LaunchedEffect(Unit){vm.message.collectLatest{snackbar.showSnackbar(it)}}
    FirstNotificationPermission(ready && unlocked && route=="home" && !updateState.prompt,vm)
    fun rawNavigate(to:String){
        snackbar.currentSnackbarData?.dismiss()
        focus.clearFocus();keyboard?.hide()
        // Each new contact owns its saved state, including across activity recreation.
        val destination=when(to) {
            "contact/new"->"contact/new/${com.poyal.perilog.data.newId()}"
            "request/new"->"request/new/${com.poyal.perilog.data.newId()}"
            else->to
        }
        if(destination in rootTabs){stack.filter{it!=destination}.forEach{screenState.removeState(it)};stack=listOf(destination);tab=destination}
        else if(destination!=route)stack=stack+destination
    }
    fun rawBack(){if(stack.size>1){snackbar.currentSnackbarData?.dismiss();focus.clearFocus();keyboard?.hide();screenState.removeState(stack.last());stack=stack.dropLast(1)}}
    fun openWidget(target:WidgetTarget,fresh:Snapshot) {
        when(target.screen) {
            "record" -> {
                if(target.valid()) {
                    val day=fresh.dailyProgress(target.value)
                    focus.clearFocus();keyboard?.hide()
                    if("edit" in stack)screenState.removeState("edit")
                    vm.edit(day.resume?.id,day.resume?.kind ?: "MACHINE",target.value,fresh)
                    editingId=vm.editor.value?.id
                    stack=stack.filterNot {it=="edit"}.ifEmpty {listOf("home")}+"edit"
                } else rawNavigate("home")
            }
            "appointment" -> rawNavigate(if(fresh.appointments.any {it.id==target.value})"appointment/${target.value}"else"appointments")
            "appointments" -> rawNavigate("appointments")
            "newAppointment" -> rawNavigate("appointment/new")
            else -> rawNavigate("home")
        }
    }
    fun openDate(destination:TreatmentExit,saveChanges:Boolean=false) {
        vm.openDate(destination.date,destination.recordId,saveChanges) {
            focus.clearFocus();keyboard?.hide()
            editingId=vm.editor.value?.id
            pendingExit=TreatmentExit()
            dateChoice=TreatmentDateChoice()
        }
    }
    fun finishExit(destination:TreatmentExit) {
        if(destination.kind=="date") {openDate(destination);return}
        val index=stack.indexOf("edit")
        if(index>=0) {
            vm.endEditing()
            stack.drop(index).forEach{screenState.removeState(it)}
            stack=stack.take(index).ifEmpty{listOf("home")}
            editingId=null
        }
        pendingExit=TreatmentExit()
        dateChoice=TreatmentDateChoice()
        when(destination.kind) {
            "back" -> if(index<0)rawBack()
            "route" -> rawNavigate(destination.route)
            "widget" -> destination.widget?.let {target->scope.launch {
                try {openWidget(target,vm.repository.snapshot())}
                catch(e:Exception) {
                    if(e is kotlinx.coroutines.CancellationException)throw e
                    vm.message.emit("화면을 열지 못했어요. 다시 시도해 주세요.")
                }
            }}
        }
    }
    fun requestExit(destination:TreatmentExit) {
        if(vm.busy.value)return
        dateChoice=TreatmentDateChoice()
        val hasEditor="edit" in stack && vm.editor.value!=null
        val invalid=vm.inputErrors.isNotEmpty() || (route!="edit" && vm.editorHiddenErrors)
        if(hasEditor && (vm.editorChanged || invalid)) {
            focus.clearFocus();keyboard?.hide();pendingExit=destination
        } else finishExit(destination)
    }
    fun requestDate(day:String) {
        if(vm.busy.value || pendingExit.kind.isNotEmpty() || dateChoice.date.isNotEmpty())return
        vm.recordsForDate(day) {records->
            focus.clearFocus();keyboard?.hide()
            if(records.size>1)dateChoice=TreatmentDateChoice(day,records)
            else requestExit(TreatmentExit("date",date=day,recordId=records.singleOrNull()?.id))
        }
    }
    fun navigate(to:String) {
        if("edit" in stack && (to.startsWith("guide") || to=="settings/vitality" || to=="stats/vitality")) {
            if(route=="edit")vm.editorHiddenErrors=vm.inputErrors.isNotEmpty()
            rawNavigate(to)
        } else if("edit" in stack)requestExit(TreatmentExit("route",to))
        else rawNavigate(to)
    }
    fun back(){if(route=="edit")requestExit(TreatmentExit("back"))else rawBack()}
    fun editor(id:String?=null,kind:String="MACHINE",day:String=com.poyal.perilog.data.today()){
        vm.edit(id,kind,day);editingId=vm.editor.value?.id;rawNavigate("edit")
    }
    LaunchedEffect(widgetRequest?.id,ready,unlocked,busy) {
        val request=widgetRequest ?: return@LaunchedEffect
        if(!ready || !unlocked || busy)return@LaunchedEffect
        // Consume once; a saved pending destination survives activity recreation.
        onWidgetHandled()
        val current=vm.editor.value
        if("edit" in stack && current!=null && request.target.screen=="record" && request.target.value==current.date) {
            pendingExit=TreatmentExit()
            dateChoice=TreatmentDateChoice()
            val index=stack.indexOf("edit")
            stack.drop(index+1).forEach{screenState.removeState(it)}
            stack=stack.take(index+1)
        } else if("edit" !in stack && vm.inputErrors.isNotEmpty()) {
            vm.message.emit("입력 중인 숫자 형식을 먼저 확인해 주세요. 작성한 내용은 유지했어요.")
        } else requestExit(TreatmentExit("widget",widget=request.target))
    }
    LaunchedEffect(ready,route){if(ready && route=="edit" && vm.editor.value==null){if(editingId!=null && (s.treatments.any{it.id==editingId} || s.drafts.any{it.id==editingId}))vm.edit(editingId)else back()}}
    val readOnly=route in listOf("settings/transfer","settings/protection","settings/reset","settings/palette","settings/calendar") || route.startsWith("stock/") || route.startsWith("stockHistory/") || route.startsWith("guide/") || route.startsWith("requestDetail/") || route.startsWith("appointmentStock/") || route.startsWith("appointmentDetail/")
    BackHandler(unlocked && stack.size>1 && (!editing || readOnly || route=="stats/vitality")){back()}
    if(!unlocked) return
    CompositionLocalProvider(LocalInputErrors provides vm.inputErrors,LocalHelpAction provides {navigate("guide/${if(route=="edit" && vm.editor.value?.kind=="MANUAL")"manual"else guideForRoute(route)}")}){PerilogTheme(s.preferences.darkMode){
        val colors=MaterialTheme.colorScheme
        if (ready && unlocked) UpdatePrompt(updateState, updates::dismissPrompt) {
            updates.dismissPrompt(); navigate("updates"); updates.download()
        }
        val benchmarkTags = if (com.poyal.perilog.BuildConfig.BUILD_TYPE == "benchmark")
            Modifier.semantics { testTagsAsResourceId = true } else Modifier
        Box(Modifier.fillMaxSize().then(benchmarkTags)) {
        Scaffold(containerColor=Color.Transparent,contentColor=colors.onBackground,
            bottomBar={if(!management && !WindowInsets.isImeVisible)NavigationBar(containerColor=colors.surface.copy(alpha=.97f),tonalElevation=0.dp){
                listOf(Triple("home","홈",Icons.Outlined.Home),Triple("records","기록",Icons.Outlined.Description),Triple("stats","통계",Icons.Outlined.BarChart),Triple("stock","재고",Icons.Outlined.Inventory2)).forEach{(id,label,icon)->
                    NavigationBarItem(selected=tab==id,onClick={navigate(id)},icon={Icon(icon,label)},label={Text(label)},
                        colors=NavigationBarItemDefaults.colors(selectedIconColor=colors.primary,selectedTextColor=colors.primary,indicatorColor=colors.primaryContainer,unselectedIconColor=colors.onSurfaceVariant,unselectedTextColor=colors.onSurfaceVariant))
                }
            }}){padding->
            Box(Modifier.fillMaxSize().background(colors.background)
                .padding(padding).consumeWindowInsets(padding).imePadding()) {
                if(!ready)CircularProgressIndicator(Modifier.align(Alignment.Center))else key(route){screenState.SaveableStateProvider(route){when {
                    route=="home"->HomeScreen(s,vm,date,{navigate("settings")},{id,kind,day->editor(id,kind,day)},::navigate,{navigate("stock")})
                    route=="records"->RecordsScreen(s,vm,snackbar,{navigate("recordTable")}){id,kind,day->editor(id,kind,day)}
                    route=="recordTable"->RecordTableScreen(s,vm,::back){t->editor(t.id,t.kind,t.date)}
                    route=="stats"->StatsScreen(s,vm,settings={navigate("settings/vitality")}){editor(it)}
                    route=="stats/vitality"->StatsScreen(s,vm,preview=currentEditor,back=::back,settings={navigate("settings/vitality")},open=null)
                    route=="stock"->StockScreen(s,vm,::navigate)
                    route=="requests"->ReplenishmentListScreen(s,::navigate,::back)
                    route=="guide"->GuideScreen(null,::navigate,::back)
                    route.startsWith("guide/")->GuideScreen(route.substringAfter('/'),::navigate,::back)
                    route.startsWith("requestDetail/")->ReplenishmentDetailScreen(s,route.substringAfter('/'),::navigate,::back)
                    route.startsWith("requestReceive/")->RequestReceiptScreen(s,vm,route.substringAfter('/'),::back)
                    route.startsWith("appointmentStock/")->StockForecastScreen(s,vm,route.substringAfterLast('/'),now,::navigate,::back)
                    route.startsWith("appointmentDetail/")->AppointmentDetailScreen(s,route.substringAfter('/'),now,::navigate,::back,vm)
                    route.startsWith("request/")->ReplenishmentEditor(s,vm,route.substringAfterLast('/'),if(route.startsWith("request/copy/"))route.split('/')[2]else null,::navigate,::back,if(route.startsWith("request/appointment/"))route.split('/')[2]else null)
                    route=="products"->ProductsScreen(s,::navigate,::back)
                    route=="templates"->TemplatesScreen(s,vm,::navigate,::back)
                    route=="stockHistory" || route=="receipts"->StockHistoryScreen(s,vm,null,::navigate,::back){editor(it)}
                    route=="about"->AboutScreen(updates,::back)
                    route=="updates"->UpdatesScreen(updates,::back)
                    route=="settings"->SettingsScreen(s,::navigate,::back)
                    route=="settings/vitality"->VitalitySettingsScreen(s,vm,::back)
                    route=="settings/calendar"->CalendarSettingsScreen(vm,::back)
                    route in listOf("settings/display","settings/notifications","settings/lock","settings/backup","settings/basis")->PreferenceSettingsScreen(s,vm,route.substringAfter('/'),::back)
                    route in listOf("settings/transfer","settings/protection","settings/reset")->DataSettingsScreen(s,vm,route.substringAfter('/'),::back)
                    route=="settings/palette"->PaletteSettingsScreen(s,vm,::back)
                    route=="widgets"->WidgetSettingsScreen(::back)
                    route=="edit"->key(currentEditor?.id){TreatmentScreen(s,vm,::back,::requestDate,::navigate){finishExit(TreatmentExit("back"))}}
                    route=="appointments"->AppointmentsScreen(s,vm,now,::navigate,::back)
                    route=="departments"->DepartmentsScreen(s,vm,::navigate,::back)
                    route=="careTemplates"->CareTemplatesScreen(s,vm,::navigate,::back)
                    route=="contacts"->ContactsScreen(s,vm,::navigate,::back)
                    route=="contacts/order"->ContactOrderScreen(s,vm,::back)
                    route.startsWith("appointment/next/")->AppointmentEditor(s,vm,route.substringAfterLast('/'),true,::navigate,::back)
                    route.startsWith("appointment/")->AppointmentEditor(s,vm,route.substringAfter('/'),false,::navigate,::back)
                    route.startsWith("department/")->DepartmentEditor(s,vm,route.substringAfter('/'),::back)
                    route.startsWith("care/")->CareTemplateEditor(s,vm,route.substringAfter('/'),::back)
                    route.startsWith("contact/")->ContactEditor(s,vm,route.substringAfterLast('/'),route.startsWith("contact/new/"),::back)
                    route.startsWith("product/")->ProductEditor(s,vm,route.substringAfter('/'),::back)
                    route.startsWith("template/")->TemplateEditor(s,vm,route.substringAfter('/'),::back)
                    route.startsWith("receipt/")->ReceiptEditor(s,vm,route.substringAfter('/'),::back)
                    route.startsWith("stockHistory/")->StockHistoryScreen(s,vm,route.substringAfter('/'),::navigate,::back){editor(it)}
                    route.startsWith("stock/")->StockDetailScreen(s,route.substringAfter('/'),::navigate,::back)
                    route.startsWith("count/")->StockCountScreen(s,vm,route.substringAfter('/'),::back)
                    route.startsWith("adjustment/")->StockAdjustmentScreen(s,vm,route.substringAfter('/'),::back)
                }}}
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
        }
        TopSnackbarHost(snackbar,Modifier.align(Alignment.TopCenter)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(top=8.dp,start=16.dp,end=16.dp))
        if(dateChoice.date.isNotEmpty())TreatmentDateDialog(s,dateChoice.date,dateChoice.records,
            onDismiss={dateChoice=TreatmentDateChoice()},
            onSelect={id->requestExit(TreatmentExit("date",date=dateChoice.date,recordId=id))})
        if(pendingExit.kind.isNotEmpty())AlertDialog(
            onDismissRequest={if(!busy)pendingExit=TreatmentExit()},
            title={Text("저장하지 않은 변경사항이 있어요")},
            text={Text(if(pendingExit.kind=="date")"${pendingExit.date} 기록으로 이동하기 전에 현재 날짜의 변경사항을 저장할까요?"
                else "변경사항을 버리고 나갈까요? 기존 기록과 재고는 그대로 유지돼요.")},
            containerColor=colors.surface,
            confirmButton={ButtonRow {
                SmallButton(onClick={pendingExit=TreatmentExit()},enabled=!busy){Text("계속 입력")}
                SmallButton(onClick={finishExit(pendingExit)},enabled=!busy,contentColor=colors.error){Text(if(pendingExit.kind=="date")"버리고 이동"else"변경사항 버리고 나가기")}
                if(pendingExit.kind=="date")SmallButton(onClick={openDate(pendingExit,true)},
                    enabled=!busy && vm.inputErrors.isEmpty() && currentEditor?.validDwellTime()==true,emphasized=true){Text("저장하고 이동")}
            }})
        }
    }}
}
