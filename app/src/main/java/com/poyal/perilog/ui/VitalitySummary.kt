@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.poyal.perilog.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poyal.perilog.data.*
import com.poyal.perilog.domain.*
import java.time.LocalDate
import java.util.Locale

private val PressureStatus.title get() = when (this) {
    PressureStatus.IN_RANGE -> "정상"
    PressureStatus.HIGH -> "높음"
    PressureStatus.LOW -> "낮음"
    PressureStatus.MIXED -> "높음·낮음"
    PressureStatus.SEVERE, PressureStatus.URGENT -> "위험"
    PressureStatus.INVALID -> "입력 확인"
    PressureStatus.MISSING -> "미입력"
}

private data class PressureColors(val dot: Color, val ink: Color, val background: Color)

@Composable
private fun PressureStatus.colors(): PressureColors {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    return when (this) {
        PressureStatus.IN_RANGE -> if (dark) PressureColors(Color(0xFF63DFAC),Color(0xFF92E9BD),Color(0xFF143F36))
            else PressureColors(Color(0xFF16945A),Color(0xFF0C7047),Color(0xFFE2F5EB))
        PressureStatus.HIGH, PressureStatus.LOW, PressureStatus.MIXED ->
            if (dark) PressureColors(Color(0xFFFFAB55),Color(0xFFFFC68B),Color(0xFF503218))
            else PressureColors(Color(0xFFED8219),Color(0xFF994408),Color(0xFFFFF0DA))
        PressureStatus.URGENT, PressureStatus.SEVERE ->
            if (dark) PressureColors(Color(0xFFFF868A),Color(0xFFFFBFC0),Color(0xFF592331))
            else PressureColors(Color(0xFFD63045),Color(0xFFAA192B),Color(0xFFFFE8EB))
        else -> PressureColors(scheme.onSurfaceVariant,scheme.onSurfaceVariant,scheme.surfaceVariant)
    }
}

@Composable
private fun PressureBadge(status: PressureStatus, arrow: Boolean = false) {
    val colors = status.colors()
    Row(Modifier.background(colors.background, CircleShape).padding(horizontal=8.dp,vertical=4.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        Spacer(Modifier.size(8.dp).background(colors.dot,CircleShape))
        Text(status.title, color=colors.ink, style=MaterialTheme.typography.labelMedium,
            fontWeight=FontWeight.Bold, fontSize=13.sp, modifier=Modifier.weight(1f,fill=false))
        if (arrow) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight,null,Modifier.size(15.dp),colors.ink)
    }
}

private const val EMERGENCY = "가슴 통증, 호흡곤란, 갑작스러운 마비나 언어 장애가 있으면 즉시 119에 연락하세요."
private const val PERSONAL_URGENT = "의료진과 정한 긴급 연락 방법을 따르세요."

private fun PressureStatus.advice(detail: Boolean): String? = when (this) {
    PressureStatus.SEVERE -> if (!detail) EMERGENCY else
        "$EMERGENCY 증상이 없으면 1분 이상 뒤 다시 재고, 여전히 매우 높으면 즉시 의료진에게 연락하세요."
    PressureStatus.URGENT -> if (!detail) PERSONAL_URGENT else
        "$PERSONAL_URGENT 위급한 증상이 있으면 즉시 119에 연락하세요."
    PressureStatus.HIGH -> if (detail) "안정을 취한 뒤 혈압을 다시 확인해 주세요." else null
    PressureStatus.LOW, PressureStatus.MIXED -> if (detail) "어지럽거나 낮은 혈압이 이어지면 투석실에 연락하세요." else null
    else -> null
}

@Composable
private fun PressureAdvice(status: PressureStatus, detail: Boolean) {
    val message = status.advice(detail) ?: return
    val colors = status.colors()
    Text(message,Modifier.fillMaxWidth().background(colors.background,MaterialTheme.shapes.small).padding(12.dp),
        color=colors.ink,style=MaterialTheme.typography.bodyMedium)
}

private val Treatment.pressureText get() = "${systolic ?: "—"} / ${diastolic ?: "—"}"
private fun Int?.asWeight() = this?.let { "${it/1000.0} kg" } ?: "—"

@Composable
internal fun PressurePreview(t: Treatment, targets: PersonalTargets) {
    val status = pressureStatus(t.systolic,t.diastolic,targets)
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
        verticalArrangement=Arrangement.spacedBy(6.dp),itemVerticalAlignment=Alignment.CenterVertically) {
        Text("${t.pressureText} mmHg",fontWeight=FontWeight.Bold)
        PressureBadge(status)
    }
}

internal enum class ReadingLayout { SUMMARY, INPUT, STATISTICS }

@Composable
internal fun VitalityPanel(
    records: List<Treatment>, t: Treatment, settings: VitalitySettings, past: Boolean,
    layout: ReadingLayout = ReadingLayout.SUMMARY
) {
    val status = pressureStatus(t.systolic,t.diastolic,settings.targets)
    val ready = status != PressureStatus.INVALID && status != PressureStatus.MISSING
    var show by rememberSaveable(t.id,t.date) { mutableStateOf(false) }
    val click = if (ready) Modifier.clip(MaterialTheme.shapes.small)
        .clickable(onClickLabel="혈압 상세 열기",role=Role.Button) { show=true }
        .testTag("pressure-status") else Modifier
    when (layout) {
        ReadingLayout.SUMMARY -> AdaptivePair(first={
            Column(Modifier.fillMaxWidth().heightIn(min=72.dp),horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(6.dp,Alignment.CenterVertically)) {
                Text(t.weightGrams.asWeight(),style=MaterialTheme.typography.headlineSmall)
                Hint("몸무게")
            }
        },second={
            Column(Modifier.fillMaxWidth().then(click).heightIn(min=72.dp),
                horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(6.dp,Alignment.CenterVertically)) {
                Text(t.pressureText,style=MaterialTheme.typography.headlineSmall)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp,Alignment.CenterHorizontally),
                    itemVerticalAlignment=Alignment.CenterVertically) {
                    Text("혈압 · mmHg",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if (status!=PressureStatus.MISSING) PressureBadge(status,ready)
                }
            }
        })
        ReadingLayout.INPUT -> if (status!=PressureStatus.MISSING) {
            Row(Modifier.fillMaxWidth().then(click).heightIn(min=48.dp),horizontalArrangement=Arrangement.End,
                verticalAlignment=Alignment.CenterVertically) { PressureBadge(status,ready) }
        }
        ReadingLayout.STATISTICS -> FlowRow(Modifier.fillMaxWidth().then(click).heightIn(min=48.dp),
            horizontalArrangement=Arrangement.SpaceBetween,verticalArrangement=Arrangement.spacedBy(5.dp),
            itemVerticalAlignment=Alignment.CenterVertically) {
            Text("${t.pressureText} mmHg",style=MaterialTheme.typography.titleMedium)
            if (status!=PressureStatus.MISSING) PressureBadge(status,ready)
        }
    }
    if (!past) PressureAdvice(status,detail=false)
    if (show && ready) PressureDetail(t,records,settings.targets,status,past) { show=false }
}

@Composable
internal fun VitalitySheet(title: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest=dismiss, sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
        containerColor=colors.surfaceContainerLowest,contentColor=colors.onSurface,
        dragHandle=null,shape=RoundedCornerShape(topStart=26.dp,topEnd=26.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal=20.dp).padding(top=10.dp,bottom=20.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.align(Alignment.CenterHorizontally).size(36.dp,4.dp).background(colors.outlineVariant,CircleShape))
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,fontSize=20.sp)
                IconButton(onClick=dismiss) { Icon(Icons.Outlined.Close,"$title 닫기") }
            }
            content()
        }
    }
}

@Composable
private fun PressureDetail(t: Treatment, records: List<Treatment>, targets: PersonalTargets,
    status: PressureStatus, past: Boolean, close: () -> Unit) {
    val sys = pressureMeasure(requireNotNull(t.systolic),true,targets)
    val dia = pressureMeasure(requireNotNull(t.diastolic),false,targets)
    val fluid = remember(t,records) { t.fluidSource(records) }
    val reason = when (status) {
        PressureStatus.IN_RANGE -> "수축기와 이완기 모두 설정한 참고 범위 안에 있어요."
        PressureStatus.SEVERE -> "혈압이 매우 높아요."
        PressureStatus.URGENT -> "설정한 긴급 연락 기준에 해당해요."
        else -> listOf("수축기" to sys,"이완기" to dia).mapNotNull { (name,m) ->
            when (m.status) {
                PressureStatus.HIGH -> "${name}가 상한 이상이에요."
                PressureStatus.LOW -> "${name}가 하한보다 낮아요."
                else -> null
            }
        }.joinToString(" ")
    }
    VitalitySheet("혈압 상세",close) {
        FlowRow(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp),
            itemVerticalAlignment=Alignment.CenterVertically) {
            Text(t.pressureText,style=MaterialTheme.typography.headlineMedium)
            Hint("mmHg")
            PressureBadge(status)
        }
        Text(if(past)"${t.date}의 기록이에요. $reason" else reason,style=MaterialTheme.typography.bodyLarge)
        if(!past) PressureAdvice(status,detail=true)
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer,MaterialTheme.shapes.medium)
            .padding(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
                itemVerticalAlignment=Alignment.CenterVertically) {
                Text("혈압 참고 범위",fontWeight=FontWeight.Bold)
                Hint("mmHg")
            }
            PressureScale("수축기",sys)
            PressureScale("이완기",dia)
        }
        Text("함께 보는 수치",fontWeight=FontWeight.Bold)
        DetailValue(Icons.Outlined.MonitorWeight,if(past)"${t.date} 몸무게" else "오늘 몸무게",t.weightGrams.asWeight())
        val label = when {
            fluid==null -> "총 제수량"
            fluid.id==t.id -> if(past)"당일 총 제수량" else "이번 총 제수량"
            else -> {
                val date = LocalDate.parse(fluid.date)
                val short = if (fluid.date.take(4)==t.date.take(4)) "${date.monthValue}월 ${date.dayOfMonth}일" else fluid.date
                "지난 총 제수량 · $short"
            }
        }
        DetailValue(Icons.Outlined.WaterDrop,label,fluid?.totalUf()?.let { String.format(Locale.KOREA,"%,d mL",it) } ?: "미입력")
        Hint(if (past) "과거 측정값을 현재 기준으로 표시했어요."
            else "표시는 기록을 비교하기 위한 참고용이에요. 의료진과 정한 범위를 우선해 주세요.")
        Action("닫기",close)
    }
}

@Composable
private fun DetailValue(icon: ImageVector, label: String, value: String) {
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
        itemVerticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.padding(end=8.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Icon(icon,null,Modifier.size(18.dp),MaterialTheme.colorScheme.onSurfaceVariant)
            Hint(label)
        }
        Text(value,fontWeight=FontWeight.Bold)
    }
}

@Composable
private fun PressureScale(name: String, measure: PressureMeasure) {
    val scheme = MaterialTheme.colorScheme
    val dot = measure.status.colors().dot
    val zone = if (scheme.surface.luminance()<.5f) Color(0xFF33795D) else Color(0xFF9BDABE)
    val (value,low,high) = measure
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
            itemVerticalAlignment=Alignment.CenterVertically) {
            Text("$name $value",style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.Bold)
            Text("$low 이상 $high 미만",style=MaterialTheme.typography.bodySmall,
                color=scheme.onSurfaceVariant)
        }
        Canvas(Modifier.fillMaxWidth().height(20.dp)) {
            val radius = 8.dp.toPx()
            val width = (high-low).coerceAtLeast(1).toFloat()
            val start = high - 1.85f*width
            fun point(n: Int) = Offset(radius+(size.width-2*radius)*((n-start)/(3*width)).coerceIn(0f,1f),center.y)
            val thickness = 7.dp.toPx()
            drawLine(scheme.outlineVariant,Offset(radius,center.y),Offset(size.width-radius,center.y),thickness,StrokeCap.Round)
            drawLine(zone,point(low),point(high),thickness,StrokeCap.Round)
            drawCircle(scheme.surfaceContainerLowest,radius,point(value))
            drawCircle(dot,radius-2.dp.toPx(),point(value))
        }
    }
}
