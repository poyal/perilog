package com.poyal.perilog.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyal.perilog.data.*
import com.poyal.perilog.domain.*

private enum class TargetField(val title: String) {
    PRESSURE("혈압 범위"), URGENT("긴급 연락 기준"), WEIGHT("목표 건체중")
}

@Composable
internal fun VitalitySettingsScreen(s: Snapshot, vm: JournalViewModel, back: () -> Unit) {
    val busy by vm.busy.collectAsStateWithLifecycle()
    val today by vm.calendarDay.collectAsStateWithLifecycle()
    val editor by vm.editor.collectAsStateWithLifecycle()
    val original = s.preferences.vitality
    var targets by rememberJsonState("vitality") { original.targets }
    var editing by rememberSaveable { mutableStateOf<TargetField?>(null) }
    var reset by rememberSaveable { mutableStateOf(false) }
    val preview = editor?.takeIf { it.kind=="MACHINE" } ?: s.dailyProgress(today).machine?.takeIf { it.saved }
    EditorPage("건강 관리 기준","",targets!=original.targets,back,{
        val overrides = targets.takeUnless { it==defaultVitalityTargets }
        vm.preferences("건강 관리 기준을 저장했어요",onSaved=back) {
            it.copy(vitality=it.vitality.copy(personal=overrides))
        }
    },targets.validationError()==null,"기준 저장",busy) {
        Paper {
            Section("혈압 기준 · mmHg")
            Hint("처음 채운 하한은 일반 성인의 저혈압 기준, 상한은 복막투석 환자의 혈압 목표를 참고했어요. 의료진과 정한 값이 있으면 변경하세요.")
            TargetField.entries.forEach { field ->
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                Reference(field.title,targets.summary(field)) { editing=field }
            }
        }
        Paper {
            Section("적용 미리보기")
            if(preview?.systolic!=null && preview.diastolic!=null) {
                if(preview.date!=today) Hint(preview.date)
                PressurePreview(preview,targets)
            } else Hint("혈압을 기록하면 설정한 범위와 비교할 수 있어요.")
            Hint("‘정상’은 두 수치가 참고 범위 안에 있다는 뜻이에요. 이전 기록도 현재 기준으로 비교해요.")
        }
        SmallButton(onClick={reset=true},contentColor=MaterialTheme.colorScheme.error){Text("기본값으로 복원")}
    }
    editing?.let { field ->
        TargetEditor(field,targets,{editing=null}) { targets=it;editing=null }
    }
    if(reset) Confirm("기본값으로 복원할까요?","혈압 범위를 처음 값으로 되돌리고 긴급 연락 기준과 목표 건체중을 지워요. 기준 저장을 눌러야 반영돼요.",
        {reset=false}) { targets=defaultVitalityTargets;reset=false }
}

private fun PersonalTargets.summary(field: TargetField): String {
    if (field==TargetField.WEIGHT) return dryWeightGrams?.let { "${it/1000.0} kg" } ?: "미설정"
    fun PressureRange.summary() = if (field==TargetField.PRESSURE) "$lower 이상 $upper 미만" else
        listOfNotNull(urgentLow?.let { "$it 이하" },urgentHigh?.let { "$it 이상" })
            .joinToString(" · ").ifEmpty { "미설정" }
    if (field==TargetField.URGENT && systolic.urgentLow==null && systolic.urgentHigh==null &&
        diastolic.urgentLow==null && diastolic.urgentHigh==null) return "미설정"
    return "수축기 ${systolic.summary()}\n이완기 ${diastolic.summary()}"
}

@Composable
private fun Reference(label: String, summary: String, edit: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick=edit).heightIn(min=48.dp),verticalArrangement=Arrangement.Center) {
        val large = LocalDensity.current.fontScale>1.2f
        val value: @Composable () -> Unit = {
            Text(summary,style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold,
                color=MaterialTheme.colorScheme.primary)
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(label,Modifier.weight(1f))
            if (!large) value()
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight,null,Modifier.size(18.dp))
        }
        if (large) value()
    }
}

@Composable
private fun TargetEditor(field: TargetField, initial: PersonalTargets, close: () -> Unit, apply: (PersonalTargets)->Unit) {
    var draft by rememberJsonState(field.name) { initial }
    val errors=remember { mutableStateMapOf<String,String>() }
    val message=draft.validationError()
    var attempted by rememberSaveable { mutableStateOf(false) }
    val urgent=field==TargetField.URGENT
    VitalitySheet(field.title,close) {
        CompositionLocalProvider(LocalInputErrors provides errors) {
            if(field==TargetField.WEIGHT) {
                Hint("의료진이 정한 값이 있으면 입력하세요. 몸무게와의 차이로 위험을 판단하지 않아요.")
                NumberInput("목표 건체중 · 선택",draft.dryWeightGrams,{draft=draft.copy(dryWeightGrams=it)},"kg",1000)
            } else {
                Hint(if(urgent)"의료진이 안내한 항목만 입력하세요. 하한 이하 또는 상한 이상이면 위험으로 표시해요."
                    else "하한보다 낮으면 ‘낮음’, 상한 이상이면 ‘높음’으로 표시해요.")
                PressureInputs("수축기",draft.systolic,urgent) { draft=draft.copy(systolic=it) }
                PressureInputs("이완기",draft.diastolic,urgent) { draft=draft.copy(diastolic=it) }
                if(urgent) Hint("공통 위험 안내는 수축기 180 초과 또는 이완기 120 초과 시 적용돼요. 위급한 증상이 있으면 수치와 관계없이 119에 연락하세요.")
            }
        }
        if (attempted && message!=null) Text(message,color=MaterialTheme.colorScheme.error)
        ButtonRow {
            SmallButton(onClick=close){Text("취소")}
            SmallButton(onClick={attempted=true;if(message==null) apply(draft)},enabled=errors.isEmpty(),emphasized=true){Text("적용")}
        }
    }
}

@Composable
private fun PressureInputs(label: String, range: PressureRange, urgent: Boolean, change: (PressureRange)->Unit) {
    val title=if(urgent) "$label 긴급" else label
    AdaptivePair(first={
        NumberInput("$title 하한",if(urgent)range.urgentLow else range.lower,
            {change(if(urgent)range.copy(urgentLow=it) else range.copy(lower=it))},"mmHg")
    },second={
        NumberInput("$title 상한",if(urgent)range.urgentHigh else range.upper,
            {change(if(urgent)range.copy(urgentHigh=it) else range.copy(upper=it))},"mmHg")
    })
}
