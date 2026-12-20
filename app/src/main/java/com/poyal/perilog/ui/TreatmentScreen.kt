@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.poyal.perilog.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyal.perilog.data.*
import com.poyal.perilog.domain.*

@Composable fun TreatmentScreen(s:Snapshot,vm:JournalViewModel,back:()->Unit,onDateChange:(String)->Unit,navigate:(String)->Unit,onSaved:()->Unit) {
    val t by vm.editor.collectAsStateWithLifecycle()
    val current=t ?: return
    val focus=LocalFocusManager.current
    val calculationHelpFocus = remember { FocusRequester() }
    val inputErrors=LocalInputErrors.current
    var quantities by rememberSaveable(current.id){mutableStateOf(false)}
    var beforeExpanded by rememberSaveable(current.id){mutableStateOf(!current.saved || current.weightGrams==null || current.systolic==null || current.diastolic==null)}
    var editMeasurements by rememberSaveable(current.id){mutableStateOf(false)}
    val displayed = when {
        inputErrors.isEmpty() -> current
        else -> current.copy(
            weightGrams=if("몸무게" in inputErrors.values)null else current.weightGrams,
            machineUf=if(inputErrors.values.any { it in setOf("초기배액량","기계 제수량","이 기록의 이전 주입 기준") })null else current.machineUf)
    }
    var options by rememberSaveable(current.id){mutableStateOf(!current.validDwellTime())}
    var calculation by rememberSaveable(current.id){mutableStateOf(false)}
    var discard by rememberSaveable{mutableStateOf(false)}
    var error by rememberSaveable{mutableStateOf("")}
    fun update(next:Treatment)=vm.change(next)
    val beforeComplete=current.weightGrams!=null && current.systolic!=null && current.diastolic!=null
    val compositionComplete=current.items.isNotEmpty() || current.usageConfirmed
    val recordComplete=current.initialDrain!=null && current.machineUf!=null
    Page(if(current.kind=="MACHINE")"치료 기록"else"추가투석",back=back,
        actions={
            if(current.kind=="MACHINE") IconButton(onClick={navigate("stats/vitality")},enabled=inputErrors.isEmpty()) {
                Icon(Icons.AutoMirrored.Outlined.ShowChart,"통계 미리보기")
            }
        },
        footer={Action("기록 저장",{vm.save(current.items.isNotEmpty() || current.usageConfirmed,onSaved)},
            !vm.busy.collectAsState().value && inputErrors.isEmpty() && current.validDwellTime())}) {
        DateControl(current.date,{if(it<=today()){onDateChange(it);error=""}else error="미래 날짜에는 치료 기록을 등록할 수 없어요."},showQuickDates=true)
        if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error)
        if(current.kind=="MACHINE") {
            Paper {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    CompletionBadge(beforeComplete);Section("활력 상태");Spacer(Modifier.weight(1f))
                    IconButton(onClick={focus.clearFocus();if(beforeExpanded)beforeExpanded=false else editMeasurements=true},
                        enabled=!beforeExpanded || inputErrors.values.none{it in setOf("몸무게","수축기 혈압","이완기 혈압")}) {
                        Icon(if(beforeExpanded)Icons.Outlined.ExpandLess else Icons.Outlined.Edit,
                            if(beforeExpanded)"활력 상태 접기"else"활력 상태 수정")
                    }
                }
                val day by vm.calendarDay.collectAsStateWithLifecycle()
                if(beforeExpanded) {
                    current.sourceDate?.let{Hint("$it 측정값을 참고해 불러왔어요. 이 기록의 측정값으로 확인해 주세요.")}
                    MeasurementInputs(current,::update)
                    val pressure=current.systolic to current.diastolic
                    var settled by remember(current.id){mutableStateOf(pressure)}
                    LaunchedEffect(pressure) {
                        kotlinx.coroutines.delay(600)
                        settled=pressure
                    }
                    if (settled==pressure && inputErrors.values.none { it=="수축기 혈압" || it=="이완기 혈압" }) {
                        VitalityPanel(s.treatments,displayed,s.preferences.vitality,current.date!=day,ReadingLayout.INPUT)
                    }
                } else VitalityPanel(s.treatments,displayed,s.preferences.vitality,current.date!=day)
                if (editMeasurements) MeasurementEditor(current,{editMeasurements=false}) {
                    update(it)
                    editMeasurements=false
                }
            }
        }
        Paper {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if(current.kind=="MACHINE")CompletionBadge(compositionComplete)
                Section("사용 구성");Spacer(Modifier.weight(1f))
            }
            if(s.templates.none{it.id==current.usageTemplateId})current.compositionColor(s)?.let{color->
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    ColorDot(color,18,"${current.compositionName(s)} 대표")
                    Text(current.compositionName(s),style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold)
                }
            }
            if(current.items.isEmpty())Hint("사용한 품목을 선택해 주세요.")else ProductChips(s,current.items)
            if(s.templates.isEmpty())Hint("설정 → 사용 구성에서 자주 쓰는 조합을 만들어 보세요.")
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                s.templates.forEach { template ->
                    val selected=current.usageTemplateId==template.id
                    SelectionChip(selected,{
                        if(!selected) {
                            update(current.copy(items=template.items.map{it.copy(batchId=null)},usageTemplateId=template.id,
                                usageTemplateName=template.name,usageTemplateColor=template.color))
                            quantities=false
                        }
                    },label={Text(template.name)},leadingIcon={ColorDot(template.color,18,"${template.name} 대표")})
                }
            }
            SmallButton(onClick={quantities=!quantities}){Text(if(quantities)"수량 조정 마치기"else"이번 기록만 수량 조정")}
            if(current.items.isEmpty())Row(verticalAlignment=Alignment.CenterVertically){Checkbox(current.usageConfirmed,{update(current.copy(usageConfirmed=it))});Text("이 기록에서는 사용한 물품이 없어요",Modifier.weight(1f))}
        }
        if(quantities) {
            Hint("이 기록의 품목과 수량만 바꿔요. 저장한 사용 구성은 그대로예요.")
            if(s.products.isEmpty())Paper{Hint("설정 또는 재고에서 사용하는 품목을 먼저 등록해 주세요.")}
            ItemQuantityEditor(s,current.items,{update(current.copy(items=it))},batches=true)
        }
        if(current.kind=="MACHINE")Paper {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                CompletionBadge(recordComplete);Section("투석 기록")
            }
            AdaptivePair(first={NumberInput("초기배액량",current.initialDrain,{update(current.copy(initialDrain=it))},"mL",large=true)},second={
                NumberInput("기계 제수량",current.machineUf,{update(current.copy(machineUf=it))},"mL",signed=true,large=true)
            })
            if(current.machineUf!=null)SmallButton(onClick={update(current.copy(machineUf=current.machineUf.let{-it}))}){Text("제수량 + / − 바꾸기")}
            Surface(color=MaterialTheme.colorScheme.primaryContainer,shape=MaterialTheme.shapes.medium,modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("제수량",fontWeight=FontWeight.Bold)
                        IconButton(
                            modifier = Modifier.focusRequester(calculationHelpFocus),
                            onClick = {
                                focus.clearFocus()
                                calculationHelpFocus.requestFocus()
                                calculation = true
                            }
                        ){Icon(Icons.Outlined.HelpOutline,"제수량 도움말",Modifier.size(20.dp))}
                    }
                    Text(current.totalUf()?.let{"$it mL"} ?: "—",style=MaterialTheme.typography.headlineLarge)
                }
            }
        }else Paper {
            Section("배액 기록 · 선택");Hint("물품만 저장해도 추가투석 기록이 완료돼요.")
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("g","kg","mL").forEach{unit->SelectionChip(current.drainUnit==unit,{
                update(current.copy(drainUnit=unit,manualDrain=if((current.drainUnit=="mL")!=(unit=="mL"))null else current.manualDrain,previousFill=if(unit=="mL")current.previousFill else null))
            },{Text(unit)})}}
            NumberInput(if(current.drainUnit=="mL")"배액량"else"배액무게",current.manualDrain,{update(current.copy(manualDrain=it))},current.drainUnit,if(current.drainUnit=="kg")1000 else 1)
            if(current.drainUnit=="mL") {
                NumberInput("이 배액에 해당하는 이전 주입량 · 선택",current.previousFill,{update(current.copy(previousFill=it))},"mL")
                current.totalUf()?.let{Text("제수량 $it mL",style=MaterialTheme.typography.titleLarge)}
            }else Hint("무게 그대로 보관해요. 부피 환산이나 용기 무게 자동 차감은 하지 않아요.")
        }
        Paper {
            SmallButton(onClick={options=!options}){Icon(Icons.Outlined.Notes,null);Spacer(Modifier.width(8.dp));Text(if(current.kind=="MACHINE")"평균저류시간 · 메모 ${if(options)"접기"else"추가"}"else"메모 ${if(options)"접기"else"추가"}")}
            if(options) {
                if(current.kind=="MACHINE")DurationControl(current.dwellMinutes){update(current.copy(dwellMinutes=it))}
                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(current.interrupted,{update(current.copy(interrupted=it))});Text("중단·재시작 등 특이사항이 있었어요",Modifier.weight(1f))}
                OutlinedTextField(current.memo,{update(current.copy(memo=it))},label={Text("메모")},modifier=Modifier.fillMaxWidth(),minLines=2)
            }
        }
        Hint("기록 저장을 눌러야 입력한 내용이 저장돼요. 사용 물품도 기록 저장 시 재고에 반영해요.")
        if(s.drafts.any{it.id==current.id})SmallButton(onClick={discard=true},contentColor=MaterialTheme.colorScheme.error){Text("이 초안 버리기")}
    }
    if(calculation && current.kind=="MACHINE")AlertDialog(onDismissRequest={calculation=false},title={Text("제수량 도움말")},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("초기배액량 − 이전 최종 주입 설정값 + 기계 제수량",style=MaterialTheme.typography.bodyMedium)
            Hint("설정값 기준으로 자동 계산해요. 이전 최종 주입 설정값은 이 기록에 따로 보관해요.")
            NumberInput("이 기록의 이전 주입 기준",current.basisMl,{update(current.copy(basisMl=it))},"mL")
            Hint("초기배액량, 기계 제수량, 이전 주입 기준이 모두 있어야 제수량을 계산해요.")
        }},containerColor=MaterialTheme.colorScheme.surface,confirmButton={
            val dialogFocus = LocalFocusManager.current
            val keyboard = LocalSoftwareKeyboardController.current
            SmallButton(onClick = {
                dialogFocus.clearFocus()
                keyboard?.hide()
                calculation = false
            }) { Text("닫기") }
        })
    if(discard)Confirm("초안을 버릴까요?","기존에 저장한 기록과 사용 내역은 유지됩니다.",{discard=false}){vm.discard(current.id){discard=false;onSaved()}}
}
@Composable internal fun TreatmentDateDialog(s:Snapshot,date:String,records:List<Treatment>,onDismiss:()->Unit,onSelect:(String)->Unit) {
    SelectionDialog("$date 기록 선택",onDismiss) {
        Hint("열 기록을 선택해 주세요. 최근에 작성한 기록부터 표시해요.")
        records.forEachIndexed { index,t ->
            Column(Modifier.fillMaxWidth().clickable{onSelect(t.id)}.testTag("date-record-${t.id}").padding(vertical=12.dp),
                verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Section("${records.size-index}번째 ${if(t.kind=="MACHINE")"기계투석"else"추가투석"} · ${if(t.complete())"완료"else"미완료"}${if(!t.saved)" · 초안"else""}")
                Text(t.compositionName(s),style=MaterialTheme.typography.bodyMedium)
                Text(if(t.kind=="MACHINE")"몸무게 ${t.weightGrams?.let{"${it/1000.0} kg"} ?: "—"} · 혈압 ${t.systolic ?: "—"}/${t.diastolic ?: "—"} · 제수량 ${t.totalUf()?.let{"$it mL"} ?: "—"}"
                    else "배액 ${t.manualDrain?.let{if(t.drainUnit=="kg")(it/1000.0).toString()else it.toString()} ?: "—"} ${t.drainUnit}",
                    style=MaterialTheme.typography.bodyMedium)
            }
            if(index<records.lastIndex)HorizontalDivider()
        }
    }
}

@Composable
private fun MeasurementInputs(t: Treatment, change: (Treatment)->Unit) {
    NumberInput("몸무게",t.weightGrams,{change(t.copy(weightGrams=it))},"kg",1000)
    AdaptivePair(first={
        NumberInput("수축기 혈압",t.systolic,{change(t.copy(systolic=it))},"mmHg")
    },second={
        NumberInput("이완기 혈압",t.diastolic,{change(t.copy(diastolic=it))},"mmHg")
    })
}

@Composable
private fun MeasurementEditor(t: Treatment, close: ()->Unit, apply: (Treatment)->Unit) {
    var draft by rememberJsonState(t.id) { t }
    val errors=remember { mutableStateMapOf<String,String>() }
    val valid=pressureStatus(draft.systolic,draft.diastolic,null)!=PressureStatus.INVALID
    VitalitySheet("측정값 수정",close) {
        CompositionLocalProvider(LocalInputErrors provides errors) {
            MeasurementInputs(draft) { draft=it }
        }
        if(!valid) Text("혈압 수치와 수축기·이완기 순서를 확인해 주세요.",color=MaterialTheme.colorScheme.error)
        Hint("변경한 값은 기록 저장을 눌러야 저장돼요.")
        Action("적용",{apply(t.copy(weightGrams=draft.weightGrams,systolic=draft.systolic,diastolic=draft.diastolic))},
            enabled=valid && errors.isEmpty())
    }
}
