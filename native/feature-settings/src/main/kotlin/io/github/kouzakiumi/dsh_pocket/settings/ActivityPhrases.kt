package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.Calendar

// Pool membership and order from 2.3.25 ui/chat/activity_copy.dart. Android tips only.
internal class ActivityPhrases(val s: L10n) {
    val thinkingPhrases by lazy {
        listOf(
            s.activityThinkingUntangle, s.activityThinkingWorkThrough, s.activityThinkingGears,
            s.activityThinkingSecond, s.activityThinkingSmoking, s.activityThinkingOnIt, s.activityThinkingNoRush,
            s.activityThinkingPonder, s.activityThinkingLogic, s.activityThinkingBrain, s.activityThinkingSort,
            s.activityThinkingMemory, s.activityThinkingStorm, s.activityThinkingSavor, s.activityThinkingMoment,
            s.activityThinkingHeadScratch, s.activityThinkingPlayOut, s.activityThinkingLoading,
            s.activityThinkingMulling, s.activityThinkingBreakDown, s.activityThinkingTrain,
            s.activityThinkingSomething, s.activityThinkingJog, s.activityThinkingPicture,
            s.activityThinkingBubbles, s.activityThinkingWaves, s.activityThinkingCoffee, s.activityThinkingDraft,
            s.activityThinkingComing, s.activityThinkingBubbling, s.activityThinkingTackle,
            s.activityThinkingSpark, s.activityThinkingLogicFirst, s.activityThinkingLocate,
            s.activityThinkingInvestigate, "loading 99%", s.activityThinkingGif, s.activityThinkingLook,
            s.activityThinkingInteresting, s.activityThinkingHands
        )
    }
    val waitingPhrases by lazy {
        listOf(
            s.activityWaitingCall, s.activityWaitingOnWay, s.activityWaitingSpeak, s.activityWaitingWords,
            s.activityWaitingAwake, s.activityWaitingStretch, s.activityWaitingYawn, s.activityWaitingComing,
            s.activityWaitingText, s.activityWaitingQueue, s.activityWaitingBrew, s.activityWaitingWater,
            s.activityWaitingWarmup, s.activityWaitingMeditate, s.activityWaitingBlink, s.activityWaitingMoment
        )
    }
    val writingPhrases by lazy {
        listOf(
            s.activityWritingWords, s.activityWritingTyping, s.activityWritingInspired, s.activityWritingOnIt,
            s.activityWritingCareful, s.activityWritingFlow, s.activityWritingPlain, s.activityWritingIdeas,
            s.activityWritingKeys, s.activityWritingAlmost, s.activityWritingTell, s.activityWritingFast,
            s.activityWritingBreeze, s.activityWritingFormat
        )
    }
    val universalTipPhrases by lazy {
        listOf(
            s.activityTipTapTrace, s.activityTipHoldSpeed, s.activityTipSteer, s.activityTipSendModes,
            s.activityTipSlash, s.activityTipMention, s.activityTipCompact, s.activityTipPlan, s.activityTipGoal,
            s.activityTipExport, s.activityTipSwipePanel, s.activityTipHoldSettings, s.activityTipFork,
            s.activityTipEditResend, s.activityTipVoiceCall, s.activityTipReadAloud, s.activityTipShareReplay,
            s.activityTipArchiveRestore, s.activityTipWebMode, s.activityTipRemoteHosts, s.activityTipAllFeatures,
            s.activityTipSchedules
        )
    }
    val androidTipPhrases by lazy {
        listOf(
            s.activityTipAndroidPhoneControl
        )
    }
    val nightPhrases by lazy {
        listOf(
            s.activityNightAscend, s.activityNightHello, s.activityNightOwl, s.activityNightMoon,
            s.activityNightSlow, s.activityNightChampion, s.activityNightSleepy, s.activityNightMidnight,
            s.activityNightOpen, s.activityNightStars, s.activityNightDawn
        )
    }
    val weekendPhrases by lazy {
        listOf(
            s.activityWeekendChill, s.activityWeekendHere, s.activityWeekendCompany, s.activityWeekendOnline,
            s.activityWeekendSneak, s.activityWeekendWorking, s.activityWeekendMode, s.activityWeekendBugs,
            s.activityWeekendSkin
        )
    }
    val zodiac by lazy {
        listOf(
            s.activityZodiacRat, s.activityZodiacOx, s.activityZodiacTiger, s.activityZodiacRabbit,
            s.activityZodiacDragon, s.activityZodiacSnake, s.activityZodiacHorse, s.activityZodiacGoat,
            s.activityZodiacMonkey, s.activityZodiacRooster, s.activityZodiacDog, s.activityZodiacPig
        )
    }
    val rarePhrases by lazy {
        listOf(
            s.activityRareSsr, s.activityRareUr, s.activityRareLegend, s.activityRareOrange, s.activityRareEgg,
            s.activityRareChosen, s.activityRareHidden, s.activityRareChat, s.activityRareMax,
            s.activityRareLucky, s.activityRareCritical, s.activityRareNextLevel
        )
    }
    val failPhrases by lazy {
        listOf(
            s.activityFailCrash, s.activityFailOops, s.activityFailRun, s.activityFailTrip, s.activityFailWrong,
            s.activityFailHiccup, s.activityFailBroken, s.activityFailLocal, s.activityFailYesterday,
            s.activityFailTough, s.activityFailCrack, s.activityFailPressure, s.activityFailCareless,
            s.activityFailSlip, s.activityFailTryAgain, s.activityFailChance
        )
    }
    val testPassPhrases by lazy {
        listOf(
            s.activityTestGreen, s.activityTestAllGreen, s.activityTestFirstTry, s.activityTestNoErrors,
            s.activityTestPassed, s.activityTestSolid
        )
    }
    val testFailPhrases by lazy {
        listOf(
            s.activityTestRed, s.activityTestInvestigate, s.activityTestStubborn, s.activityTestFix
        )
    }
    val gitCommitPhrases by lazy {
        listOf(
            s.activityGitCommitSave, s.activityGitSaved, s.activityGitCommitRelief
        )
    }
    val gitPushPhrases by lazy {
        listOf(
            s.activityGitPushed, s.activityGitPushDone, s.activityGitCodeOut
        )
    }
    val installPhrases by lazy {
        listOf(
            s.activityInstallDone, s.activityInstallInternet, s.activityInstallPackages
        )
    }
    val tier5 by lazy {
        listOf(
            s.activityThinkingFiveMinutes, s.activityThinkingSerious, s.activityThinkingTricky,
            s.activityThinkingAscend, s.activityThinkingAlmostPromise, s.activityThinkingLongWay,
            s.activityThinkingWrapping, s.activityThinkingSong, s.activityThinkingBigMove,
            s.activityThinkingSimple
        )
    }
    val tier1 by lazy {
        listOf(
            s.activityThinkingOneMinute, s.activityThinkingChallenge, s.activityThinkingDig,
            s.activityThinkingNotSimple, s.activityThinkingDeep, s.activityThinkingBurning,
            s.activityThinkingNearlyClear, s.activityThinkingTwisty, s.activityThinkingWorkout,
            s.activityThinkingStay
        )
    }
    val tier30 by lazy {
        listOf(
            s.activityThinkingCloser, s.activityThinkingThirtySeconds, s.activityThinkingSoon,
            s.activityThinkingAnotherPass, s.activityThinkingTrack, s.activityThinkingLead,
            s.activityThinkingCircles, s.activityThinkingAnyMoment, s.activityThinkingStillLocate
        )
    }
    fun holiday(local: Calendar): List<String>? {
        val year = local.get(Calendar.YEAR)
        val month = local.get(Calendar.MONTH) + 1
        val day = local.get(Calendar.DAY_OF_MONTH)
        val lunar = when (year) {
            2025 -> 1 to 29
            2026 -> 2 to 17
            2027 -> 2 to 6
            2028 -> 1 to 26
            2029 -> 2 to 13
            2030 -> 2 to 3
            2031 -> 1 to 23
            2032 -> 2 to 11
            2033 -> 1 to 31
            2034 -> 2 to 19
            2035 -> 2 to 8
            else -> null
        }
        if (lunar != null) {
            val first = (local.clone() as Calendar).apply { set(year, lunar.first - 1, lunar.second) }
            if (local.get(Calendar.DAY_OF_YEAR) - first.get(Calendar.DAY_OF_YEAR) in 0..6) {
                return listOf(s.activityLunarCheers, s.activityLunarCode, s.activityLunarEnvelope,
                    s.activityLunarSpring, s.activityLunarGreeting, s.activityLunarCodeGreeting,
                    s.activityLunarZodiac(zodiac[(year - 4) % 12]))
            }
        }
        return when (month * 100 + day) {
            101 -> listOf(
                s.activityNewYearCheers, s.activityNewYearDay, s.activityNewYearBugs, s.activityNewYearFirstLine,
                s.activityNewYearWork
            )
            214 -> listOf(
                s.activityValentineCode, s.activityValentineLove, s.activityValentineDate,
                s.activityValentineKeyboard
            )
            314 -> listOf(
                s.activityPiDay, "3.1415926…", s.activityPiCircle
            )
            401 -> listOf(
                s.activityAprilFools, s.activityAprilBug, s.activityAprilErrors, s.activityAprilKidding
            )
            501 -> listOf(
                s.activityLaborWorking, s.activityLaborPride, s.activityLaborSpirit
            )
            601 -> listOf(
                s.activityChildrenDay, s.activityChildrenHeart, s.activityChildrenCode
            )
            1024 -> listOf(
                s.activityProgrammerCheers, s.activityProgrammerDay, s.activityProgrammer1024,
                s.activityProgrammerCode
            )
            1031 -> listOf(
                s.activityHalloween, s.activityHalloweenTreat, s.activityHalloweenCode
            )
            1224 -> listOf(
                s.activityChristmasEve, s.activityChristmasEveThinking, s.activityChristmasEveGift
            )
            1225 -> listOf(
                s.activityChristmas, s.activityChristmasCompany, s.activityChristmasEgg,
                s.activityChristmasReindeer
            )
            1231 -> listOf(
                s.activityYearEndEve, s.activityYearEndLast, s.activityYearEndReady, s.activityYearEndSeeYou
            )
            else -> null
        }
    }
}
