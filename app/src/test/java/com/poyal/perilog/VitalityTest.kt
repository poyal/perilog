package com.poyal.perilog

import com.poyal.perilog.data.*
import com.poyal.perilog.domain.*
import org.junit.Assert.*
import org.junit.Test

class VitalityTest {
    private val targets = PersonalTargets(PressureRange(100, 140, 90, 160), PressureRange(60, 90, 50, 110), 54500)

    @Test fun referenceRangeIncludesLowerBoundsAndExcludesUpperBounds() {
        fun status(s: Int?, d: Int?) = pressureStatus(s,d,null)
        assertEquals(PressureStatus.IN_RANGE,status(117,77))
        assertEquals(PressureStatus.IN_RANGE,status(90,60))
        assertEquals(PressureStatus.IN_RANGE,status(139,89))
        assertEquals(PressureStatus.LOW,status(89,65))
        assertEquals(PressureStatus.LOW,status(120,59))
        assertEquals(PressureStatus.LOW,status(91,55))
        assertEquals(PressureStatus.MIXED,status(140,59))
        assertEquals(PressureStatus.SEVERE,status(181,59))
        assertEquals(PressureStatus.HIGH,status(140,78))
        assertEquals(PressureStatus.HIGH,status(117,90))
        assertEquals(PressureStatus.HIGH,status(180,120))
        assertEquals(PressureStatus.SEVERE,status(181,80))
        assertEquals(PressureStatus.SEVERE,status(130,121))
        assertEquals(PressureStatus.MISSING,status(117,null))
        assertEquals(PressureStatus.MISSING,status(null,75))
        assertEquals(PressureStatus.INVALID,status(0,0))
        assertEquals(PressureStatus.INVALID,status(77,117))
    }

    @Test fun personalBoundariesAndPrecedence() {
        fun status(s: Int,d: Int) = pressureStatus(s,d,targets)
        assertEquals(PressureStatus.IN_RANGE,status(100,60))
        assertEquals(PressureStatus.IN_RANGE,status(139,89))
        assertEquals(PressureStatus.HIGH,status(140,75))
        assertEquals(PressureStatus.LOW,status(99,75))
        assertEquals(PressureStatus.LOW,status(126,59))
        assertEquals(PressureStatus.MIXED,status(140,59))
        assertEquals(PressureStatus.URGENT,status(90,65))
        assertEquals(PressureStatus.URGENT,status(140,50))
        assertEquals(PressureStatus.URGENT,status(160,69))
        assertEquals(PressureStatus.URGENT,status(148,110))
        assertEquals(PressureStatus.SEVERE,status(188,124))
        assertEquals(PressureStatus.SEVERE,pressureStatus(181,78,
            targets.copy(systolic=PressureRange(100,200))))
    }

    private fun record(day:Int, weight:Int=54000, pressure:Int=120, uf:Int?=1000, at:Long=0) =
        Treatment(date="2026-12-$day", createdAt=at, saved=true, weightGrams=weight, systolic=pressure,
            diastolic=pressure-40, initialDrain=2000, machineUf=uf)

    @Test fun fluidUsesTheEditedTreatmentOrTheLatestEligibleEarlierResult() {
        val t=record(19,uf=null)
        val prior=record(18,uf=-120)
        val rows=listOf(record(11,uf=900),prior,record(19,uf=null,at=-1),record(19,uf=740,at=1),
            record(18,at=1).copy(kind="MANUAL"),record(18,at=2).copy(saved=false),
            t.copy(date="2026-12-17",machineUf=5))
        assertEquals(prior,t.fluidSource(rows))
        assertEquals(-120,t.fluidSource(rows)?.totalUf())
        val complete=t.copy(machineUf=0)
        assertSame(complete,complete.fluidSource(rows))
        val earlierToday=record(19,uf=0,at=-2)
        assertEquals(earlierToday,t.fluidSource(rows+earlierToday))
        assertNull(t.fluidSource(emptyList()))
        assertNull(t.fluidSource(listOf(t.copy(date="2026-12-18",machineUf=1000))))
    }

    @Test fun individualScalesMatchTheCombinedStatus() {
        assertEquals(PressureMeasure(148,100,140,PressureStatus.HIGH),pressureMeasure(148,true,targets))
        assertEquals(PressureMeasure(56,60,90,PressureStatus.LOW),pressureMeasure(56,false,targets))
        assertEquals(PressureStatus.MIXED,pressureStatus(148,56,targets))
        assertEquals(PressureMeasure(56,60,90,PressureStatus.LOW),pressureMeasure(56,false,null))
        assertEquals(PressureMeasure(95,90,140,PressureStatus.IN_RANGE),pressureMeasure(95,true,null))
        assertEquals(PressureStatus.SEVERE,pressureMeasure(121,false,targets).status)
        assertEquals(PressureStatus.URGENT,pressureMeasure(160,true,targets).status)
    }

    @Test fun legacyBackupDefaultsAndUpdatedTargetsRoundTripWithoutChangingReadings() {
        val legacy=codec.decodeFromString<Snapshot>("{}")
        assertEquals(VitalitySettings(),legacy.preferences.vitality)
        val t=record(19)
        val updated=legacy.copy(treatments=listOf(t),preferences=Preferences(vitality=VitalitySettings(targets,ComparisonMode.PREVIOUS)))
        val restored=codec.decodeFromString<Snapshot>(codec.encodeToString(updated))
        validate(restored)
        assertEquals(updated,restored)
        assertEquals(PressureStatus.IN_RANGE,pressureStatus(t.systolic,t.diastolic,restored.preferences.vitality.personal))
        assertEquals(PressureStatus.IN_RANGE,pressureStatus(t.systolic,t.diastolic,null))
        assertEquals(defaultVitalityTargets,legacy.preferences.vitality.targets)
        assertNull(defaultVitalityTargets.validationError())
        assertEquals(targets,restored.preferences.vitality.targets)
        assertEquals(PressureStatus.LOW,pressureStatus(95,70,restored.preferences.vitality.targets))
        assertEquals(PressureStatus.IN_RANGE,pressureStatus(95,70,legacy.preferences.vitality.targets))
        listOf(PersonalTargets(),targets.copy(dryWeightGrams=0),
            targets.copy(systolic=PressureRange(140,140)),
            targets.copy(diastolic=PressureRange(60,90,60)),
            targets.copy(systolic=PressureRange(100,140,90,139))).forEach {
            assertNotNull(it.validationError())
            assertThrows(IllegalArgumentException::class.java) {
                validate(legacy.copy(preferences=Preferences(vitality=VitalitySettings(it))))
            }
        }
    }
}
