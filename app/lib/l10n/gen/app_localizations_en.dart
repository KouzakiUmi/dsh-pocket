// ignore: unused_import
import 'package:intl/intl.dart' as intl;

import 'app_localizations.dart';

// ignore_for_file: type=lint

/// The translations for English (`en`).
class L10nEn extends L10n {
  L10nEn([String locale = 'en']) : super(locale);

  @override
  String get a11yRestoreTitle => 'Restore accessibility automatically';

  @override
  String get searchKwA11yRestore =>
      'accessibility,restore,reconnect,automatic recovery,permission,ADB,Shizuku,Sui,root';

  @override
  String get a11yRestoreNeedsGrant => 'Authorization required';

  @override
  String get a11yRestoreNotice =>
      'Once authorized, accessibility will be turned back on if disabled in system settings. To stop phone control, turn it off in DSH Pocket.';

  @override
  String get a11yRestoreForceStop => 'After a force stop, reopen DSH Pocket to restore the service.';

  @override
  String get a11yRestoreGrant => 'Authorize and enable';

  @override
  String get a11yRestoreGrantShizuku => 'Grant with Shizuku';

  @override
  String get a11yRestoreGrantShizukuPermission => 'Authorize Shizuku, then grant';

  @override
  String get a11yRestoreGrantAdb => 'Grant with Direct ADB';

  @override
  String get a11yRestoreRootNote => 'Uses the authorized root connection to grant only this permission.';

  @override
  String get a11yRestoreSetup => 'Set up Shizuku or wireless debugging';

  @override
  String get a11yRestoreWaiting => 'Allow the request in Shizuku';

  @override
  String get a11yRestoreWaitingSui => 'Allow the request in Sui';

  @override
  String get a11yRestoreComputer => 'Or connect to a computer and run once:';

  @override
  String get a11yRestoreCopy => 'Copy command';

  @override
  String get a11yRestoreCopied => 'Command copied';

  @override
  String get accessPickTitle => 'What should DSH Pocket help with?';

  @override
  String get accessPickMessage => 'Pick any, then turn each one on';

  @override
  String get accessPickConfirm => 'Turn on selected';

  @override
  String get accessSkip => 'Skip';

  @override
  String get accessFeatureFiles => 'Read and write phone files';

  @override
  String get accessFeatureFilesNeeds => 'Needs file access';

  @override
  String get accessFeaturePet => 'Pet over other apps';

  @override
  String get accessFeaturePetNeeds => 'Needs display over other apps';

  @override
  String get accessFeaturePhone => 'Phone control';

  @override
  String get accessFeaturePhoneNeeds => 'Needs accessibility and notifications';

  @override
  String get accessFeatureBackground => 'Keep running in background';

  @override
  String get accessFeatureBackgroundNeeds => 'Tells you when tasks finish; needs notifications and background access';

  @override
  String get accessFeatureVoice => 'Voice input';

  @override
  String get accessFeatureVoiceNeeds => 'Needs the microphone';

  @override
  String get accessFeatureAlerts => 'Reply alerts';

  @override
  String get accessFeatureAlertsNeeds => 'Needs notifications';

  @override
  String accessVoiceModel(int size) {
    return 'Works offline; downloads a voice model of about $size MB';
  }

  @override
  String get accessVoiceMetered => 'You\'re on mobile data; the download will use it';

  @override
  String get accessFilesRiskBody => 'AI can read and change your photos, downloads and documents.';

  @override
  String accessStepCount(int index, int total) {
    return '$index / $total';
  }

  @override
  String get accessTurnOn => 'Turn on';

  @override
  String get accessOpenSettings => 'Open settings';

  @override
  String get accessItsSet => 'It\'s set';

  @override
  String get accessOpenAgain => 'Open again';

  @override
  String get accessIsOn => 'On';

  @override
  String get accessNotOnYet => 'Not on yet';

  @override
  String get accessDidYouSet => 'Did you turn it on there?';

  @override
  String accessWhere(String path) {
    return 'Where: $path';
  }

  @override
  String get accessOpenFailed => 'Couldn\'t open system settings';

  @override
  String get accessMicTitle => 'Allow the microphone';

  @override
  String get accessMicWhy => 'For voice input';

  @override
  String get accessStorageTitle => 'Allow file access';

  @override
  String get accessStorageWhy => 'Lets AI read and write photos, downloads and documents';

  @override
  String get accessNotifyTitle => 'Allow notifications';

  @override
  String get accessNotifyWhy => 'Tells you when a task finishes or needs you';

  @override
  String get accessBatteryTitle => 'Allow background running';

  @override
  String get accessBatteryWhy => 'Tasks keep going when you switch apps';

  @override
  String get accessVendorBackgroundWhy => 'Keeps the system from cutting tasks off in the background';

  @override
  String get accessAutostartTitle => 'Allow auto-start';

  @override
  String get accessAutostartWhy => 'Lets DSH Pocket come back after the system clears it';

  @override
  String accessVivoAutostartPath(String app) {
    return 'Permission management › Auto-start › $app';
  }

  @override
  String accessXiaomiAutostartPath(String app) {
    return 'Manage apps › $app › Autostart';
  }

  @override
  String get accessA11yTitle => 'Turn on accessibility';

  @override
  String get accessA11yWhy => 'Phone control reads the screen and taps through it';

  @override
  String get accessPopupTitle => 'Allow pop-ups in background';

  @override
  String get accessPopupWhy => 'Brings you back to DSH Pocket when phone control is done';

  @override
  String accessVivoPopupPath(String app) {
    return 'Permission management › $app › Display pop-up windows in background';
  }

  @override
  String accessXiaomiPopupPath(String app) {
    return 'Manage apps › $app › Other permissions › Display pop-up windows while running in the background';
  }

  @override
  String get accessOverlayTitle => 'Allow display over other apps';

  @override
  String get accessOverlayWhy => 'Lets your pet appear over other apps';

  @override
  String get accessOverlayGreyed => 'Switch greyed out?';

  @override
  String get accessRestrictedTitle => 'Allow restricted settings first';

  @override
  String get accessRestrictedTap =>
      'In Accessibility, tap “DSH Phone Control”; when “Restricted setting” appears, tap OK';

  @override
  String get accessRestrictedMenu =>
      'In App info, tap the three dots at the top right and choose “Allow restricted settings”';

  @override
  String get accessRestrictedAdvanced =>
      'In App info, open “Advanced settings” and turn on “Allow restricted settings”';

  @override
  String get accessRestrictedBack => 'Back in Accessibility, turn on “DSH Phone Control”';

  @override
  String get accessRestrictedHelp => 'See how';

  @override
  String get accessOpenA11y => 'Open accessibility';

  @override
  String get accessOpenAppInfo => 'Open app info';

  @override
  String get accessStateOn => 'On';

  @override
  String get accessStateOff => 'Off';

  @override
  String get accessStateVisited => 'Visited';

  @override
  String get accessStateUnknown => 'Set up';

  @override
  String get accessSummaryAllSet => 'All set';

  @override
  String accessSummaryLeft(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count still off', one: '1 still off');
    return '$_temp0';
  }

  @override
  String get accessSummaryMessage => 'Turn on the rest anytime in Settings › General › System permissions';

  @override
  String get accessFinishFailed => 'Couldn’t finish setup';

  @override
  String accessVoiceDownload(int size) {
    return 'The voice model (about $size MB) starts downloading once the engine is ready. Follow it in Settings › General › Voice input.';
  }

  @override
  String get accessPageTitle => 'System permissions';

  @override
  String get accessPageSubtitle => 'What each feature needs from Android';

  @override
  String get hostCardReadFailed => 'Could not read the host’s decision. Retry';

  @override
  String get hostCardRemoteUnsupported =>
      'This host cannot handle this card remotely. Act on the host or update its Remote plugin and reconnect.';

  @override
  String get hostCardLocalOnly => 'Create pages or approve installations on the host.';

  @override
  String get hostCardProposed => 'Awaiting your decision';

  @override
  String get hostCardEnabled => 'Plugin enabled';

  @override
  String get hostCardInstalled => 'Page installed';

  @override
  String get hostCardDismissed => 'Dismissed';

  @override
  String get hostCardRemoved => 'Removed';

  @override
  String get hostCardCreating => 'Creating page';

  @override
  String get hostCardInstalling => 'Installing';

  @override
  String get hostCardInterrupted => 'Stopped';

  @override
  String get hostCardUnconfirmed => 'The host has not confirmed the result';

  @override
  String get hostCardLeft => 'Left sidebar';

  @override
  String get hostCardRight => 'Right sidebar';

  @override
  String get hostCardPage => 'Page';

  @override
  String get hostCardAccepted => 'The host accepted the request';

  @override
  String get hostCardRefused => 'The host declined the request';

  @override
  String get hostCardApproveBuild => 'Approve listed build scripts';

  @override
  String hostCardBuilds(String names) {
    return 'Build scripts awaiting approval: $names';
  }

  @override
  String get hostCardCreate => 'Create page';

  @override
  String get hostCardDismiss => 'Dismiss';

  @override
  String get activityThinkingUntangle => 'Hmm… let me untangle this';

  @override
  String get activityThinkingWorkThrough => 'Let’s work through this';

  @override
  String get activityThinkingGears => 'Brain gears turning';

  @override
  String get activityThinkingSecond => 'Give me a second';

  @override
  String get activityThinkingSmoking => 'Brain’s working overtime';

  @override
  String get activityThinkingOnIt => 'Thinking, thinking';

  @override
  String get activityThinkingNoRush => 'One thought at a time';

  @override
  String get activityThinkingPonder => 'Let me ponder that';

  @override
  String get activityThinkingLogic => 'Sorting out the logic';

  @override
  String get activityThinkingBrain => 'Putting my brain to work';

  @override
  String get activityThinkingSort => 'Let me sort this out';

  @override
  String get activityThinkingMemory => 'Searching my memory';

  @override
  String get activityThinkingStorm => 'Brainstorming';

  @override
  String get activityThinkingSavor => 'Hmm… let that sink in';

  @override
  String get activityThinkingMoment => 'One moment, thinking';

  @override
  String get activityThinkingHeadScratch => 'Scratching my head…';

  @override
  String get activityThinkingPlayOut => 'Let’s see how this lands';

  @override
  String get activityThinkingLoading => 'Thoughts loading';

  @override
  String get activityThinkingMulling => 'Mulling it over';

  @override
  String get activityThinkingBreakDown => 'Hmm… let me break it down';

  @override
  String get activityThinkingTrain => 'All aboard the thought train';

  @override
  String get activityThinkingSomething => 'Hmm… there’s something here';

  @override
  String get activityThinkingJog => 'Taking this idea for a jog';

  @override
  String get activityThinkingPicture => 'Wait, I can picture it';

  @override
  String get activityThinkingBubbles => 'Thought bubbles';

  @override
  String get activityThinkingWaves => 'Brainwaves incoming';

  @override
  String get activityThinkingCoffee => 'Brain’s brewing coffee';

  @override
  String get activityThinkingDraft => 'Drafting it in my head';

  @override
  String get activityThinkingComing => 'Ah, it’s coming to me';

  @override
  String get activityThinkingBubbling => 'Ideas bubbling up';

  @override
  String get activityThinkingTackle => 'Rolling up my sleeves';

  @override
  String get activityThinkingSpark => 'A spark of an idea';

  @override
  String get activityThinkingLogicFirst => 'Let’s sort the logic first';

  @override
  String get activityThinkingLocate => 'Pinpointing it';

  @override
  String get activityThinkingInvestigate => 'Looking into it';

  @override
  String get activityThinkingGif => 'thinking.gif';

  @override
  String get activityThinkingLook => 'Lemme take a look';

  @override
  String get activityThinkingInteresting => 'Hmm… interesting';

  @override
  String get activityThinkingHands => 'Warming up my brain';

  @override
  String get activityThinkingFiveMinutes => 'Five minutes. Quite a project';

  @override
  String get activityThinkingSerious => 'Time to get serious';

  @override
  String get activityThinkingTricky => 'This is a bit tricky';

  @override
  String get activityThinkingAscend => 'Reaching a higher plane';

  @override
  String get activityThinkingAlmostPromise => 'Almost there, promise';

  @override
  String get activityThinkingLongWay => 'Took the scenic route';

  @override
  String get activityThinkingWrapping => 'Wrapping things up';

  @override
  String get activityThinkingSong => 'Give me one song’s worth';

  @override
  String get activityThinkingBigMove => 'Preparing the big move';

  @override
  String get activityThinkingSimple => 'Easy request. Or is it?';

  @override
  String get activityThinkingOneMinute => 'One minute, still thinking';

  @override
  String get activityThinkingChallenge => 'Now that’s a challenge';

  @override
  String get activityThinkingDig => 'Let me dig a little deeper';

  @override
  String get activityThinkingNotSimple => 'There’s more to this';

  @override
  String get activityThinkingDeep => 'Going down the rabbit hole';

  @override
  String get activityThinkingBurning => 'Brain cells firing away';

  @override
  String get activityThinkingNearlyClear => 'Almost cracked it';

  @override
  String get activityThinkingTwisty => 'This one’s a little twisty…';

  @override
  String get activityThinkingWorkout => 'Giving my brain a workout…';

  @override
  String get activityThinkingStay => 'Stay with me, almost there';

  @override
  String get activityThinkingCloser => 'Let me think this through';

  @override
  String get activityThinkingThirtySeconds => '30 seconds in, staying cool';

  @override
  String get activityThinkingSoon => 'Hang tight, nearly there';

  @override
  String get activityThinkingAnotherPass => 'Let me take another pass';

  @override
  String get activityThinkingTrack => 'Locked in, still on track';

  @override
  String get activityThinkingLead => 'Getting somewhere';

  @override
  String get activityThinkingCircles => 'Going in circles…';

  @override
  String get activityThinkingAnyMoment => 'Any moment now';

  @override
  String get activityThinkingStillLocate => 'Still narrowing it down';

  @override
  String get activityWaitingCall => 'Calling the model…';

  @override
  String get activityWaitingOnWay => 'Model’s on its way';

  @override
  String get activityWaitingSpeak => 'Waiting for a word…';

  @override
  String get activityWaitingWords => 'Finding the right words';

  @override
  String get activityWaitingAwake => 'Waking the model up…';

  @override
  String get activityWaitingStretch => 'Letting it stretch';

  @override
  String get activityWaitingYawn => 'The model just yawned';

  @override
  String get activityWaitingComing => 'Model: on my way';

  @override
  String get activityWaitingText => 'Waiting for the first words';

  @override
  String get activityWaitingQueue => 'Still in the queue';

  @override
  String get activityWaitingBrew => 'Something’s brewing';

  @override
  String get activityWaitingWater => 'Model’s taking a sip';

  @override
  String get activityWaitingWarmup => 'Letting it warm up';

  @override
  String get activityWaitingMeditate => 'Model’s meditating';

  @override
  String get activityWaitingBlink => 'Waiting for it to blink';

  @override
  String get activityWaitingMoment => 'It says, “one moment”';

  @override
  String get activityWritingWords => 'Finding the words';

  @override
  String get activityWritingTyping => 'Typing away';

  @override
  String get activityWritingInspired => 'Words flowing like magic';

  @override
  String get activityWritingOnIt => 'Writing, writing';

  @override
  String get activityWritingCareful => 'Choosing each word';

  @override
  String get activityWritingFlow => 'All in one flow';

  @override
  String get activityWritingPlain => 'Putting it in plain words';

  @override
  String get activityWritingIdeas => 'Putting ideas into words';

  @override
  String get activityWritingKeys => 'Tapping away';

  @override
  String get activityWritingAlmost => 'Almost done writing';

  @override
  String get activityWritingTell => 'Let me tell you';

  @override
  String get activityWritingFast => 'Writing up a storm';

  @override
  String get activityWritingBreeze => 'Words flying onto the page';

  @override
  String get activityWritingFormat => 'Tidying up the layout';

  @override
  String get activityNightAscend => 'Transcending bedtime…';

  @override
  String get activityNightHello => 'A little late-night hello';

  @override
  String get activityNightOwl => 'You’re a night owl too?';

  @override
  String get activityNightMoon => 'If the moon’s up, I’m up';

  @override
  String get activityNightSlow => 'Late-night brain, go easy';

  @override
  String get activityNightChampion => 'Night owl champion online';

  @override
  String get activityNightSleepy => 'Sleepy, but I’ve got this';

  @override
  String get activityNightMidnight => 'Still going past midnight';

  @override
  String get activityNightOpen => 'Open for the night shift';

  @override
  String get activityNightStars => 'Even the stars are asleep';

  @override
  String get activityNightDawn => 'Grinding into the small hours';

  @override
  String get activityWeekendChill => 'A little weekend chill';

  @override
  String get activityWeekendHere => 'Here on weekends too!';

  @override
  String get activityWeekendCompany => 'Here on days off too';

  @override
  String get activityWeekendOnline => 'No weekend shutdown';

  @override
  String get activityWeekendSneak => 'Sneaky weekend grind';

  @override
  String get activityWeekendWorking => 'Working on the weekend too?';

  @override
  String get activityWeekendMode => 'Weekend mode ON';

  @override
  String get activityWeekendBugs => 'Weekend bug fixing';

  @override
  String get activityWeekendSkin => 'Weekend-exclusive look';

  @override
  String get activityNewYearCheers => 'Happy New Year!';

  @override
  String get activityNewYearDay => 'Happy New Year';

  @override
  String get activityNewYearBugs => 'New year, new bugs';

  @override
  String get activityNewYearFirstLine => 'First line of code this year';

  @override
  String get activityNewYearWork => 'Here’s to a great start';

  @override
  String get activityValentineCode => 'Coding on Valentine’s Day too';

  @override
  String get activityValentineLove => 'Code is true love';

  @override
  String get activityValentineDate => 'No date today?';

  @override
  String get activityValentineKeyboard => 'Keyboards are my roses';

  @override
  String get activityPiDay => 'Happy π Day';

  @override
  String get activityPiCircle => 'Extra-round circles today';

  @override
  String get activityAprilFools => 'Happy April Fools’ Day';

  @override
  String get activityAprilBug => 'This bug’s a prank, right?';

  @override
  String get activityAprilErrors => 'Watch out for prank errors';

  @override
  String get activityAprilKidding => 'Just kidding, no errors';

  @override
  String get activityLaborWorking => 'Still working on Labor Day';

  @override
  String get activityLaborPride => 'A little pride in the work';

  @override
  String get activityLaborSpirit => 'Worker mode: all in';

  @override
  String get activityChildrenDay => 'Happy Children’s Day';

  @override
  String get activityChildrenHeart => 'We’re all kids at heart';

  @override
  String get activityChildrenCode => 'Cute code only today';

  @override
  String get activityProgrammerCheers => 'Happy 1024 Programmers’ Day';

  @override
  String get activityProgrammerDay => 'It’s Programmers’ Day';

  @override
  String get activityProgrammer1024 => '1024, happy coding day';

  @override
  String get activityProgrammerCode => 'Coding on our holiday too';

  @override
  String get activityHalloween => 'Happy Halloween';

  @override
  String get activityHalloweenTreat => 'Trick or treat';

  @override
  String get activityHalloweenCode => 'Code can be spooky too';

  @override
  String get activityChristmasEve => 'Happy Christmas Eve';

  @override
  String get activityChristmasEveThinking => 'Shipping on Christmas Eve';

  @override
  String get activityChristmasEveGift => 'Code tonight, gifts await';

  @override
  String get activityChristmas => 'Merry Christmas';

  @override
  String get activityChristmasCompany => 'Here with you for Christmas';

  @override
  String get activityChristmasEgg => 'A Christmas-only Easter egg';

  @override
  String get activityChristmasReindeer => 'Reindeer delivering code';

  @override
  String get activityYearEndEve => 'New Year’s Eve';

  @override
  String get activityYearEndLast => 'One last run this year';

  @override
  String get activityYearEndReady => 'Ready for the new year';

  @override
  String get activityYearEndSeeYou => 'See you next year!';

  @override
  String get activityZodiacRat => 'Rat';

  @override
  String get activityZodiacOx => 'Ox';

  @override
  String get activityZodiacTiger => 'Tiger';

  @override
  String get activityZodiacRabbit => 'Rabbit';

  @override
  String get activityZodiacDragon => 'Dragon';

  @override
  String get activityZodiacSnake => 'Snake';

  @override
  String get activityZodiacHorse => 'Horse';

  @override
  String get activityZodiacGoat => 'Goat';

  @override
  String get activityZodiacMonkey => 'Monkey';

  @override
  String get activityZodiacRooster => 'Rooster';

  @override
  String get activityZodiacDog => 'Dog';

  @override
  String get activityZodiacPig => 'Pig';

  @override
  String get activityLunarCheers => 'Happy Lunar New Year!';

  @override
  String get activityLunarCode => 'Still coding over New Year';

  @override
  String get activityLunarEnvelope => 'Red envelopes, please';

  @override
  String get activityLunarSpring => 'Happy Spring Festival';

  @override
  String get activityLunarGreeting => 'New Year greetings';

  @override
  String get activityLunarCodeGreeting => 'The code says Happy New Year';

  @override
  String get activityRareSsr => 'SSR! Rare Easter egg';

  @override
  String get activityRareUr => 'UR drop';

  @override
  String get activityRareLegend => 'Legendary drop!';

  @override
  String get activityRareOrange => 'Gold drop!';

  @override
  String get activityRareEgg => 'An Easter egg found you';

  @override
  String get activityRareChosen => 'The chosen moment';

  @override
  String get activityRareHidden => 'You found the hidden edition';

  @override
  String get activityRareChat => 'Secret chat unlocked';

  @override
  String get activityRareMax => 'Rarity MAX';

  @override
  String get activityRareLucky => 'Luck is on your side';

  @override
  String get activityRareCritical => 'Critical hit';

  @override
  String get activityRareNextLevel => 'Next-level thinking';

  @override
  String get activityFailCrash => 'Well, that went sideways';

  @override
  String get activityFailOops => 'Oops';

  @override
  String get activityFailRun => 'That didn’t run';

  @override
  String get activityFailTrip => 'A little stumble';

  @override
  String get activityFailWrong => 'That’s not right';

  @override
  String get activityFailHiccup => 'Hit a hiccup';

  @override
  String get activityFailBroken => 'That’s not working';

  @override
  String get activityFailLocal => 'It works on my machine';

  @override
  String get activityFailYesterday => 'It worked yesterday';

  @override
  String get activityFailTough => 'That’s a tough one';

  @override
  String get activityFailCrack => 'Well, that fell apart';

  @override
  String get activityFailPressure => 'Feeling the pressure';

  @override
  String get activityFailCareless => 'Got a little careless there';

  @override
  String get activityFailSlip => 'A slip of the keys';

  @override
  String get activityFailTryAgain => 'Let’s try another way';

  @override
  String get activityFailChance => 'Give me another shot';

  @override
  String get activityTestGreen => 'All tests green';

  @override
  String get activityTestAllGreen => 'All green. Nice';

  @override
  String get activityTestFirstTry => 'Passed first try!';

  @override
  String get activityTestNoErrors => 'No errors';

  @override
  String get activityTestPassed => 'It passed!';

  @override
  String get activityTestSolid => 'Looking solid';

  @override
  String get activityTestRed => 'Red. Let’s see what broke';

  @override
  String get activityTestInvestigate => 'Tests failed. Looking into it';

  @override
  String get activityTestStubborn => 'One stubborn test';

  @override
  String get activityTestFix => 'Red light. Back to fixing';

  @override
  String get activityGitCommitSave => 'Committed. Progress saved';

  @override
  String get activityGitSaved => 'Progress saved';

  @override
  String get activityGitCommitRelief => 'Committed. Peace of mind';

  @override
  String get activityGitPushed => 'Pushed';

  @override
  String get activityGitPushDone => 'Pushed. Off it goes';

  @override
  String get activityGitCodeOut => 'Code’s out the door';

  @override
  String get activityInstallDone => 'Dependencies installed';

  @override
  String get activityInstallInternet => 'Downloaded half the internet';

  @override
  String get activityInstallPackages => 'All packages present';

  @override
  String get activityMilestoneFive => 'Tools x5, getting into it';

  @override
  String get activityMilestoneTen => 'Tool combo x10';

  @override
  String get activityMilestoneTwenty => 'Tools x20, on a roll';

  @override
  String get activityMilestoneFifty => 'Tools x50, working overtime';

  @override
  String get activityRetryWait => 'Hang tight, retrying';

  @override
  String get activityRetryBackoff => 'Turned away. Backing off';

  @override
  String get activityRetryKnock => 'Knocking once more';

  @override
  String get activityRateLimited => 'Rate limited. Taking a break';

  @override
  String get activityRate429 => '429. A breather, then retry';

  @override
  String get activityRateQueue => 'Quite a queue today';

  @override
  String get activityCompactContext => 'Tidying up the context…';

  @override
  String get activityCompactBag => 'Organizing my backpack…';

  @override
  String get activityCompactSpace => 'Making some room';

  @override
  String get activityCompactMemory => 'Trimming my memory';

  @override
  String get activityCompactChats => 'Packing up old chats';

  @override
  String get activityReminderWater => 'Half an hour. Water break?';

  @override
  String get activityReminderTenMinutes => 'Ten minutes. Quite a task';

  @override
  String get activityDiffTitle => 'Turn changes';

  @override
  String get activityDiffCopied => 'Patch copied';

  @override
  String get activityDiffNoWrap => 'Don’t wrap lines';

  @override
  String get activityDiffWrap => 'Wrap lines';

  @override
  String get activityDiffCopy => 'Copy patch';

  @override
  String get activityDiffEmpty => 'Empty file, no changes to show';

  @override
  String get activityDiffNewFile => 'New file';

  @override
  String get activityDiffUnknownLines => 'Line numbers unknown';

  @override
  String get activityDiffCopyPath => 'Copy path';

  @override
  String get activityThinking => 'Thinking';

  @override
  String get activityReplyInterrupted => 'Reply (interrupted)';

  @override
  String get activityWaitingApproval => 'Waiting for approval';

  @override
  String get activityWaitingAnswer => 'Waiting for answer';

  @override
  String get activityWriting => 'Writing reply';

  @override
  String get activityThinkingNow => 'Thinking';

  @override
  String get activityRetrying => 'Retrying';

  @override
  String get activityCompacting => 'Compacting context';

  @override
  String get activityVerbRun => 'Run';

  @override
  String get activityVerbWrite => 'Write';

  @override
  String get activityVerbEdit => 'Edit';

  @override
  String get activityVerbImage => 'View image';

  @override
  String get activityVerbRead => 'Read';

  @override
  String get activityVerbFind => 'Find';

  @override
  String get activityVerbSearch => 'Search';

  @override
  String get activityVerbWebSearch => 'Search web';

  @override
  String get activityVerbWebView => 'View web';

  @override
  String get activityVerbSubagent => 'Send subagent';

  @override
  String get activityVerbTodo => 'Update to-dos';

  @override
  String get activitySecretHide => 'Hide key';

  @override
  String get activitySecretShow => 'Show key';

  @override
  String get activitySlashNoMatch => 'No matching command. Send as a message';

  @override
  String get activitySlashCommands => 'Commands';

  @override
  String get activitySlashEnterArgs => 'Enter arguments, then send';

  @override
  String get activitySlashRunIntent => 'Command · Run';

  @override
  String get activitySlashInsertIntent => 'Command · Insert';

  @override
  String get activitySlashSkillIntent => 'Skill · Insert';

  @override
  String get activityStepTitle => 'Step details';

  @override
  String get activityStepMissing => 'This step isn’t in the loaded history';

  @override
  String get activityStepQuestion => 'Question';

  @override
  String get activityStepSuccess => 'Succeeded';

  @override
  String get activityStepIncomplete => 'Incomplete';

  @override
  String get activityStepNeedsPermission => 'Needs permission';

  @override
  String get activityTools => 'Tools';

  @override
  String get activityStepDispatched => 'Dispatched';

  @override
  String get activityStepExecution => 'Execution';

  @override
  String get activityStepLocation => 'Location';

  @override
  String get activityStepArguments => 'Arguments';

  @override
  String get activityStepChanges => 'Changes';

  @override
  String get activityStepFullScreen => 'View full screen';

  @override
  String get activityStepReadContent => 'Content read';

  @override
  String get activityStepWrittenContent => 'Content written';

  @override
  String get activityStepError => 'Error';

  @override
  String get activityOutput => 'Output';

  @override
  String get activityStepResult => 'Result';

  @override
  String get activityStepDeclined => 'You declined this tool call';

  @override
  String get activityStepNoOutput => 'No output';

  @override
  String get activityStepStart => 'Started';

  @override
  String get activityDuration => 'Duration';

  @override
  String get activityFirstToken => 'First token';

  @override
  String get activityStepGeneration => 'Generation';

  @override
  String get activityStepSpeed => 'Speed';

  @override
  String get activityModel => 'Model';

  @override
  String get activityStepTiming => 'Timing';

  @override
  String get activityUsage => 'Usage';

  @override
  String get activityInput => 'Input';

  @override
  String get activityStepCacheHit => '  Cache hit';

  @override
  String get activityStepCacheMiss => '  Cache miss';

  @override
  String get activityStepCacheWrite => '  Cache write';

  @override
  String get activityStepReasoning => '  Reasoning';

  @override
  String get activityStepAnswer => '  Answer';

  @override
  String get activityStepThinking => 'Thinking';

  @override
  String get activityStepExplanation => 'Explanation';

  @override
  String get activityStepToolCalls => 'Tools called in this step';

  @override
  String get activityStepProcessing => 'Model is processing';

  @override
  String get activityApprovalAllowed => 'Allowed';

  @override
  String get activityApprovalUnanswered => 'No approval received';

  @override
  String get activityApprovalAnswered => 'Answered';

  @override
  String get activityToolRead => 'Read';

  @override
  String get activityToolWrite => 'Write';

  @override
  String get activityToolCall => 'Call tool';

  @override
  String get activityTraceTitle => 'Turn trajectory';

  @override
  String get activityTraceNotLoaded => 'This turn’s history hasn’t loaded yet';

  @override
  String get activityTraceOutputLimit => 'Output limit reached';

  @override
  String get activityTraceEngineRestarted => 'Interrupted by engine restart';

  @override
  String get activityTraceBlocked => 'Blocked';

  @override
  String get activityTraceHeading => 'Turn trajectory  ';

  @override
  String get activityTraceWaiting => 'Waiting for you';

  @override
  String get activityTraceNoSteps => 'No timed steps in this turn';

  @override
  String get activityUsageInputIncludesCache => 'Input includes cache hits';

  @override
  String get activityCacheHit => 'Cache hit';

  @override
  String get activitySummaryTodo => 'Updated to-dos';

  @override
  String get activityUsageBalance => 'DeepSeek balance';

  @override
  String get activityUsageContext => 'Context';

  @override
  String get activityUsageChat => 'This chat';

  @override
  String get activityUsageAfterMessage => 'Appears after you send a message';

  @override
  String get activityUsageWaiting => 'Waiting for context usage data';

  @override
  String get activityUsageProjected => 'Estimated next request';

  @override
  String get activityUsageLastRequest => 'Last request';

  @override
  String get activityUsageBreakdownEstimate => 'Items are estimated separately and may not sum to the exact total';

  @override
  String get activityUsageCumulativeInput => 'Total input';

  @override
  String get activityUsageContextFull => 'Context nearly full. Send /compact to compact it';

  @override
  String get activitySpanZero => '0 sec';

  @override
  String get activitySpanTiny => '<0.1 sec';

  @override
  String activityTokensTenThousands(String value) {
    return '${value}K';
  }

  @override
  String activityTokensHundredMillions(String value) {
    return '${value}M';
  }

  @override
  String activityUsageContextSemantics(String percent) {
    return 'Context $percent used, view usage';
  }

  @override
  String activityUsageSystemTokens(String tokens) {
    return 'System $tokens';
  }

  @override
  String activityUsageToolTokens(String tokens) {
    return 'Tools $tokens';
  }

  @override
  String activityUsageMessageTokens(String tokens) {
    return 'Messages $tokens';
  }

  @override
  String activityUsageTurns(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count turns total', one: '1 turn total');
    return '$_temp0';
  }

  @override
  String activityUsageCacheWriteTokens(String tokens) {
    return 'Cache write $tokens';
  }

  @override
  String activitySummaryCommands(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Ran $count commands',
      one: 'Ran 1 command',
    );
    return '$_temp0';
  }

  @override
  String activitySummaryEditedFiles(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Edited $count files',
      one: 'Edited 1 file',
    );
    return '$_temp0';
  }

  @override
  String activitySummaryReadFiles(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Read $count files', one: 'Read 1 file');
    return '$_temp0';
  }

  @override
  String activitySummarySearches(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Searched $count times',
      one: 'Searched 1 time',
    );
    return '$_temp0';
  }

  @override
  String activitySummaryWeb(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Used the web $count times',
      one: 'Used the web 1 time',
    );
    return '$_temp0';
  }

  @override
  String activitySummarySubagents(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Called subagents $count times',
      one: 'Called a subagent 1 time',
    );
    return '$_temp0';
  }

  @override
  String activitySummaryOther(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Other tools: $count calls',
      one: 'Other tools: 1 call',
    );
    return '$_temp0';
  }

  @override
  String activitySummaryTotal(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Used $count tools', one: 'Used 1 tool');
    return '$_temp0';
  }

  @override
  String activityDiffBlockMarker(int index, int total) {
    return '@@ Change $index/$total @@';
  }

  @override
  String activityDiffEditMarker(int index, int total) {
    return 'Edit $index of $total';
  }

  @override
  String activityTraceSpanSemantics(String title, String detail, String duration) {
    return '$title $detail, duration $duration';
  }

  @override
  String activityTraceGroupSemantics(String label, String duration) {
    return '$label, duration $duration';
  }

  @override
  String activityTraceEstimatedCost(String cost) {
    return '$cost (estimated at official rates)';
  }

  @override
  String activityTraceReasoningTokens(String tokens) {
    return 'Reasoning: $tokens';
  }

  @override
  String activityStepPosition(int turn, Object step) {
    return 'Turn $turn · Step $step';
  }

  @override
  String activityStepTokenSpeed(String speed) {
    return '$speed tokens/sec';
  }

  @override
  String activityStepRetryCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count times', one: '1 time');
    return '$_temp0';
  }

  @override
  String activityStepTruncated(String text, int count) {
    return '$text\n… (Showing first ${count}k chars; copy for full text)';
  }

  @override
  String activityStepLiveElapsed(String elapsed, String suffix) {
    return '$elapsed · In progress$suffix';
  }

  @override
  String activityStepCopySection(String title) {
    return 'Copy $title';
  }

  @override
  String activityStepCopiedSection(String title) {
    return 'Copied $title';
  }

  @override
  String activitySlashDescriptionArgs(String description) {
    return '$description · Enter arguments, then send';
  }

  @override
  String activitySpanSecondsText(String seconds) {
    return '$seconds sec';
  }

  @override
  String activitySpanSeconds(int seconds) {
    return '$seconds sec';
  }

  @override
  String activitySpanMinutesSeconds(int minutes, String seconds) {
    return '$minutes min $seconds sec';
  }

  @override
  String activitySpanHoursMinutes(int hours, String minutes) {
    return '$hours h $minutes min';
  }

  @override
  String activityCostUnderCent(String symbol) {
    return 'Under ${symbol}0.01';
  }

  @override
  String activityCostApprox(String symbol, String amount) {
    return '≈ $symbol$amount';
  }

  @override
  String activitySpanRetries(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Retried $count times',
      one: 'Retried 1 time',
    );
    return '$_temp0';
  }

  @override
  String activitySpanToolCalls(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Chose to call $count tools',
      one: 'Chose to call 1 tool',
    );
    return '$_temp0';
  }

  @override
  String activityRunningItems(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'among $count items', one: 'among 1 item');
    return '$_temp0';
  }

  @override
  String activityRetryAttempt(int count) {
    return 'Attempt $count';
  }

  @override
  String activityDiffFileCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count files', one: '1 file');
    return '$_temp0';
  }

  @override
  String activityDiffFileSemantics(String path, int added, int removed) {
    String _temp0 = intl.Intl.pluralLogic(added, locale: localeName, other: '$added lines added', one: '1 line added');
    String _temp1 = intl.Intl.pluralLogic(
      removed,
      locale: localeName,
      other: '$removed lines removed',
      one: '1 line removed',
    );
    return '$path, $_temp0, $_temp1';
  }

  @override
  String activityDiffEditNumber(int edit) {
    return 'Edit $edit';
  }

  @override
  String activityDiffHunkNumber(int index) {
    return 'Change $index';
  }

  @override
  String activityDiffFromLine(int line) {
    return 'From line $line';
  }

  @override
  String activityDiffEditCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Edited $count times',
      one: 'Edited 1 time',
    );
    return '$_temp0';
  }

  @override
  String activityLunarZodiac(String animal) {
    return 'Good luck in the Year of the $animal';
  }

  @override
  String activityReminderHours(int hours) {
    String _temp0 = intl.Intl.pluralLogic(
      hours,
      locale: localeName,
      other: '$hours hours straight. Take a break?',
      one: 'One hour straight. Take a break?',
    );
    return '$_temp0';
  }

  @override
  String get activityStepModelRequest => 'One model request';

  @override
  String activityStepModelRequestDetail(String detail) {
    return 'One model request · $detail';
  }

  @override
  String activityUsageEstimatedCost(String symbol, String amount) {
    return '≈ $symbol$amount';
  }

  @override
  String activitySlashCommandSemantics(String label, String name) {
    return '$label, /$name';
  }

  @override
  String get activityQuotaTitle => 'Subscription usage';

  @override
  String get activityQuotaRefresh => 'Refresh usage';

  @override
  String get activityQuotaPermissionDenied => 'This subscription can’t view usage';

  @override
  String get activityQuotaAuthError => 'Sign-in expired or denied—check your subscription login';

  @override
  String get activityQuotaNetworkError => 'Network error. Try again later.';

  @override
  String get activityQuotaRateLimited => 'Too many requests. Try again later.';

  @override
  String get activityQuotaLoading => 'Loading subscription usage…';

  @override
  String get activityQuotaUnavailable => 'Couldn’t load usage right now—try again shortly';

  @override
  String get activityQuotaUnsupported => 'This host doesn’t support usage lookup';

  @override
  String get activityQuotaSignedOut => 'Subscription is signed out';

  @override
  String get activityQuotaPrimary => 'Primary limit';

  @override
  String get activityQuotaSecondary => 'Secondary limit';

  @override
  String get activityQuotaFiveHour => '5 hours';

  @override
  String get activityQuotaSevenDay => '7 days';

  @override
  String get activityQuotaSevenDaySonnet => '7 days · Sonnet';

  @override
  String get activityQuotaSevenDayOpus => '7 days · Opus';

  @override
  String activityQuotaUsed(String value) {
    return '$value used';
  }

  @override
  String activityQuotaReset(String time) {
    return 'Resets: $time';
  }

  @override
  String get activityToolListSeparator => ', ';

  @override
  String get activityTipTapTrace => 'Tap this pill for the turn trace';

  @override
  String get activityTipHoldSpeed => 'Hold this pill for live speed';

  @override
  String get activityTipSteer => 'Send while running to steer live';

  @override
  String get activityTipSendModes => 'Hold Send to queue or interrupt';

  @override
  String get activityTipSlash => 'Type / to open slash commands';

  @override
  String get activityTipMention => 'Type @ to reference files or chats';

  @override
  String get activityTipCompact => 'Send /compact to free context';

  @override
  String get activityTipPlan => 'Send /plan to toggle plan mode';

  @override
  String get activityTipGoal => 'Send /goal to set a long-run goal';

  @override
  String get activityTipExport => 'Send /export to save chat as ZIP';

  @override
  String get activityTipSwipePanel => 'Swipe left for chat info & panel';

  @override
  String get activityTipHoldSettings => 'Hold Settings gear to search';

  @override
  String get activityTipFork => 'Hold a reply to fork or retry';

  @override
  String get activityTipEditResend => 'Hold your message to edit & resend';

  @override
  String get activityTipVoiceCall => 'Tap + for interruptible voice call';

  @override
  String get activityTipReadAloud => 'Tap Read Aloud below any reply';

  @override
  String get activityTipShareReplay => 'Shared links can replay & continue';

  @override
  String get activityTipArchiveRestore => 'Find archived chats via search';

  @override
  String get activityTipWebMode => 'Switch to full DSH Web anytime';

  @override
  String get activityTipRemoteHosts => 'Connect PCs via Remote or SSH';

  @override
  String get activityTipAllFeatures => 'Use the hub button for all tools';

  @override
  String get activityTipSchedules => 'Use Schedules for recurring runs';

  @override
  String get activityTipAndroidPhoneControl => 'Phone Control lets AI tap for you';

  @override
  String get activityTipIosLiveActivity => 'Track runs on Dynamic Island';

  @override
  String get activityTipIosLinux => 'Add Alpine Linux in Local Engine';

  @override
  String get activityTipIosPhoneControl => 'Phone Control uses local dev link';

  @override
  String get activityTipOhosSystemActions => 'System Actions opens apps for you';

  @override
  String get activityTipOhosLinux => 'Enable Linux in Settings for CLI';

  @override
  String get activityTipOhosWidget => 'Pin Companion card to home screen';

  @override
  String get activityDocumentRender => 'Render document';

  @override
  String get activityDocumentConvert => 'Convert document';

  @override
  String get activityDocumentRecalculate => 'Recalculate workbook';

  @override
  String activityDocumentPages(String pages) {
    return 'Pages $pages';
  }

  @override
  String get agentApiKeyUseAccount => 'Sign in with an account';

  @override
  String get agentApiKeyAccountSignedIn => 'Signed in';

  @override
  String get agentApiKeyAccountBrowser => 'Sign in to ChatGPT in a browser';

  @override
  String get agentApiKeyUse => 'Use an API key';

  @override
  String get agentApiKeyClaudeHint => 'Anthropic, or a compatible provider such as DeepSeek, Kimi or Zhipu';

  @override
  String get agentApiKeyCodexHint => 'OpenAI, or a service compatible with the Responses API';

  @override
  String get agentApiKeyUseGemini => 'Use a Gemini API key';

  @override
  String get agentApiKeyGeminiHint => 'A key created in Google AI Studio';

  @override
  String get agentApiKeyGeminiHelper => 'Created in Google AI Studio; kept only on the host and not shown again';

  @override
  String get agentApiKeyNewChatsOnly => 'Changes apply to new chats; chats already open keep theirs.';

  @override
  String agentApiKeySwitched(String name) {
    return 'New chats will use the $name API key';
  }

  @override
  String agentApiKeySwitchFailed(String reason) {
    return 'Couldn\'t switch: $reason';
  }

  @override
  String agentApiKeyRemoveTitle(String name) {
    return 'Remove the $name API key?';
  }

  @override
  String get agentApiKeyRemoveBody => 'The key saved on the Host is deleted too. Chats already open aren\'t affected.';

  @override
  String get agentApiKeyProvider => 'Provider';

  @override
  String get agentApiKeyOfficial => 'Official';

  @override
  String get agentApiKeyCustom => 'Custom';

  @override
  String get agentApiKeyCustomClaudeHint => 'An Anthropic-compatible endpoint';

  @override
  String get agentApiKeyCustomCodexHint => 'An endpoint that speaks the OpenAI Responses API';

  @override
  String get agentApiKeyUrlInvalid => 'Use an https:// address without credentials, a query or a key in it';

  @override
  String get agentApiKeyMissing => 'Enter the API key';

  @override
  String get agentApiKeyInvalid => 'The key can\'t contain spaces or non-ASCII characters';

  @override
  String get agentApiKeyStaysOnHost => 'Kept on the Host only and not shown again';

  @override
  String agentApiKeyReplaces(String tail) {
    return 'Replaces the saved key ($tail)';
  }

  @override
  String get agentApiKeyModel => 'Model (optional)';

  @override
  String get agentApiKeyModelHint => 'Leave empty for the provider\'s default';

  @override
  String get agentApiKeySaving => 'Saving…';

  @override
  String agentApiKeySaveFailed(String reason) {
    return 'Couldn\'t save: $reason';
  }

  @override
  String get agentBackendGroup => 'Agent engine';

  @override
  String get agentBackendDsh => 'DSH';

  @override
  String get agentBackendDshSubtitle => 'Built into DSH Pocket';

  @override
  String get agentBackendDetecting => 'Looking for agents on this host…';

  @override
  String get agentBackendReady => 'Ready';

  @override
  String get agentBackendNeedsLogin => 'Sign-in needed';

  @override
  String get agentBackendNotInstalled => 'Not installed';

  @override
  String get agentBackendInstallComponent => 'Tap to install';

  @override
  String get agentBackendInstalling => 'Installing…';

  @override
  String agentBackendInstallFailed(String detail) {
    return 'Install failed: $detail';
  }

  @override
  String agentBackendInstalled(String name) {
    return '$name is ready';
  }

  @override
  String get agentBackendStale => 'Outdated';

  @override
  String get agentBackendAcp => 'ACP';

  @override
  String agentBackendHowToInstall(String name) {
    return 'Install $name on this host';
  }

  @override
  String agentBackendLoginHint(String name) {
    return '$name isn\'t signed in. Run it once on the host to sign in, or follow its prompt after you start a chat.';
  }

  @override
  String get agentBackendBusy => 'Still working on the last message; send once it finishes';

  @override
  String get agentBackendOffline => 'Lost the connection to the host; reconnecting';

  @override
  String agentBackendStarting(String name) {
    return 'Starting $name…';
  }

  @override
  String get agentBackendRunning => 'Running';

  @override
  String agentBackendPlaceholder(String name) {
    return 'Message $name…';
  }

  @override
  String agentBackendEmptyHint(String name) {
    return '$name runs this chat on the host and keeps going if you leave.';
  }

  @override
  String get agentBackendHistory => 'Past sessions';

  @override
  String agentBackendHistoryTitle(String name) {
    return '$name sessions';
  }

  @override
  String get agentBackendHistoryEmpty => 'No sessions to continue yet';

  @override
  String get agentBackendHistoryFailed => 'Couldn\'t read past sessions';

  @override
  String get agentBackendDetectFailed => 'Couldn\'t check; tap to retry';

  @override
  String get agentBackendMore => 'More agents';

  @override
  String get agentBackendUseAnyway => 'Use anyway';

  @override
  String get agentOpenTooMany => 'The host is running as many agent sessions as it can; end one first';

  @override
  String agentOpenNotInstalled(String name) {
    return '$name isn\'t installed on the host yet; install it and try again';
  }

  @override
  String agentOpenSignIn(String name) {
    return '$name isn\'t signed in; sign in and try again';
  }

  @override
  String get agentOpenTimeout => 'The host hasn\'t answered; try again in a moment';

  @override
  String get agentSubmitUnsure => 'Not sure this message got through. Check the chat for it before sending again';

  @override
  String get agentProvidersNone => 'No model service connected yet';

  @override
  String agentProvidersReadyCount(int count) {
    return '$count services connected';
  }

  @override
  String get agentProvidersConnected => 'Connected';

  @override
  String get agentProvidersAccounts => 'Sign in with an account';

  @override
  String get agentProvidersPlan => 'Uses a plan you already pay for, with no separate per-use billing';

  @override
  String get agentProvidersKeys => 'Use an API key';

  @override
  String agentProvidersAll(int count) {
    return 'All providers ($count)';
  }

  @override
  String get agentProvidersCustom => 'Custom endpoint';

  @override
  String get agentProvidersCustomHint => 'A URL and a key for a service that speaks the OpenAI or Anthropic API';

  @override
  String get agentProvidersNote => 'Sign-ins and keys stay on the host and apply to new chats';

  @override
  String get agentProvidersViaAccount => 'Account';

  @override
  String get agentProvidersViaHost => 'Set up on the host';

  @override
  String agentProvidersFromHost(String source) {
    return 'From $source on the host';
  }

  @override
  String agentProvidersDisconnectTitle(String name) {
    return 'Disconnect $name?';
  }

  @override
  String get agentProvidersDisconnectBody => 'The sign-in or key the host saved for it is deleted.';

  @override
  String agentProvidersUnavailable(String name) {
    return 'Can\'t read $name\'s sign-in; install or update it on the Agents page first';
  }

  @override
  String agentProviderLoginTitle(String name) {
    return 'Connect $name';
  }

  @override
  String get agentProviderStarting => 'Getting ready…';

  @override
  String get agentProviderWorking => 'Working…';

  @override
  String get agentProviderOpen => 'Open sign-in page';

  @override
  String get agentProviderDeviceHint => 'Open the sign-in page and enter this code';

  @override
  String get agentProviderBrowserHint => 'Finish signing in in the browser, then come back';

  @override
  String get agentProviderPasteHint =>
      'After signing in, paste the address in the browser\'s address bar, or the code the page shows, here';

  @override
  String agentProviderDone(String name) {
    return '$name connected';
  }

  @override
  String get agentProviderFailed => 'Couldn\'t connect';

  @override
  String get agentEndpointsTitle => 'Custom endpoints';

  @override
  String get agentEndpointsSaved => 'Saved endpoints';

  @override
  String get agentEndpointsAdd => 'Add an endpoint';

  @override
  String get agentEndpointsEdit => 'Edit endpoint';

  @override
  String get agentEndpointsHint => 'A service that speaks the OpenAI or Anthropic API: its URL, key and model names';

  @override
  String get agentEndpointsNote => 'Once saved, its models appear in a new chat\'s model list';

  @override
  String get agentEndpointName => 'Name';

  @override
  String get agentEndpointProtocol => 'API type';

  @override
  String get agentEndpointModels => 'Models';

  @override
  String get agentEndpointModelsHint => 'Model names from the provider\'s docs; separate several with commas';

  @override
  String get agentEndpointModelsMissing => 'Enter at least one model name';

  @override
  String agentEndpointSaved(String name) {
    return 'Saved $name';
  }

  @override
  String get modelChannelsTitle => 'Model channels';

  @override
  String get modelChannelsSubtitle => 'Enter a key once; every agent that can use it shares it';

  @override
  String modelChannelsOf(String name) {
    return '$name\'s model channels';
  }

  @override
  String get modelChannelsOneHint => 'New chats run on the account, or on one channel below';

  @override
  String get modelChannelsManyHint => 'Several channels at once; pick the model in the chat';

  @override
  String get modelChannelsKeys => 'API channels';

  @override
  String get modelChannelsAdd => 'Add a channel';

  @override
  String get modelChannelsAddHint => 'A provider\'s key, or your own endpoint and key';

  @override
  String get modelChannelsUnused => 'No agent uses it yet';

  @override
  String get modelChannelsAccounts => 'What each agent runs on';

  @override
  String get modelChannelsAccountsNote =>
      'Account sign-ins belong to each agent and can\'t be shared; tap to sign in or switch.';

  @override
  String get modelChannelsAccount => 'Account sign-in';

  @override
  String get modelChannelsAll => 'Manage all channels';

  @override
  String get modelChannelsDshHint => 'DSH\'s own channels and subscriptions';

  @override
  String modelChannelsRunsOn(String name) {
    return 'Runs on $name';
  }

  @override
  String modelChannelsCount(int count) {
    return '$count channels';
  }

  @override
  String get modelChannelsLoadFailed => 'Couldn\'t read the model channels';

  @override
  String get modelChannelsUnsupported => 'This host doesn\'t support model channels yet; update it first';

  @override
  String get modelChannelAddresses => 'Addresses';

  @override
  String get modelChannelOfficial => 'official address';

  @override
  String get modelChannelGeminiUrlHint => 'Leave empty for Google\'s own address';

  @override
  String modelChannelKeyKeep(String tail) {
    return 'Leave empty to keep the current key ($tail); a new one reaches every agent using it';
  }

  @override
  String get modelChannelUsers => 'Who uses it';

  @override
  String get modelChannelNoUsers => 'As filled in, no agent can use this channel yet';

  @override
  String get modelChannelSwitches => 'Turned on, its new chats run on this channel';

  @override
  String get modelChannelDshNote => 'DSH keeps its own keys: to turn this on, type the key above again first';

  @override
  String get modelChannelDshNeedsKey => 'Type the key again to give it to DSH';

  @override
  String modelChannelGiveFailed(String names) {
    return 'Saved, but couldn\'t hand it to $names';
  }

  @override
  String get modelChannelModelsWait => 'Listed automatically once the address and key are in';

  @override
  String modelChannelModelsFound(int count) {
    return '$count models found. Tap Choose to pick the ones to use';
  }

  @override
  String get modelChannelModelsChoose => 'Choose';

  @override
  String modelChannelModelsUse(int count) {
    return 'Use these $count';
  }

  @override
  String get modelChannelModelsDefaultHint => 'The lit one is the default model. Tap another to change it';

  @override
  String modelChannelModelsManual(String reason) {
    return 'Could not list the models ($reason). Type their names, separated by commas';
  }

  @override
  String get modelChannelModelsPick => 'Choose the models to use';

  @override
  String get modelChannelRemove => 'Delete channel';

  @override
  String get modelChannelRemoveBody =>
      'It is taken back from every agent using it; they return to their account sign-in.';

  @override
  String get agentSettingsChannels => 'Model channels';

  @override
  String get agentOpenGone => 'The host no longer has this session; start a new chat';

  @override
  String get agentSessionEnded => 'This session has stopped on the host; your next message picks it up again';

  @override
  String get agentOpeningSession => 'Opening the session';

  @override
  String get agentAsleep => 'Asleep';

  @override
  String get agentWaking => 'Waking';

  @override
  String agentLoginTitle(String name) {
    return 'Sign in to $name';
  }

  @override
  String get agentLoginChecking => 'Checking sign-in…';

  @override
  String agentLoginSignedIn(String name) {
    return '$name is signed in on this host';
  }

  @override
  String get agentLoginStarting => 'Getting a sign-in code…';

  @override
  String get agentLoginEnterCode => 'Sign in in your browser, then enter this code';

  @override
  String get agentLoginTapToCopy => 'Tap to copy';

  @override
  String get agentLoginOpenPage => 'Open sign-in page';

  @override
  String agentLoginOnHost(String name) {
    return '$name signs in on the host: run this command in a terminal there.';
  }

  @override
  String get agentLoginBusy => 'Another sign-in hasn\'t finished yet';

  @override
  String get agentLoginExpired => 'The code expired. Try again.';

  @override
  String get agentLoginFailed => 'Sign-in didn\'t go through';

  @override
  String get agentUninstallTitle => 'Uninstall Agent';

  @override
  String get agentUninstallBody =>
      'Remove only the program managed by Pocket. Account credentials, settings and chat history are kept. The agent cannot be removed while in use.';

  @override
  String get agentUninstallDone => 'Agent uninstalled';

  @override
  String get agentUninstallBusy => 'Close this agent’s sessions or wait for sign-in or installation to finish.';

  @override
  String get agentUninstallFailed => 'Could not uninstall the agent. Refresh and try again.';

  @override
  String get agentUninstallUnmanaged =>
      'Pocket cannot verify that it manages this program. Uninstall it where it was installed.';

  @override
  String get agentCodexExtendedContextTitle => 'Extended context';

  @override
  String get agentCodexExtendedContextHint =>
      'This host requests 400K for GPT-6.3 and 500K for other Codex models by default. Turn on to request 872K for new or restarted sessions. Actual capacity depends on the CLI and service.';

  @override
  String get agentBackendHistoryUnsupported =>
      'This CLI doesn\'t provide a session list over ACP. Use its own CLI command in a terminal to resume a session.';

  @override
  String get channelOfficial => 'Official sign-in';

  @override
  String get channelOfficialTitle => 'Official sign-in (OAuth)';

  @override
  String get channelOfficialHint => 'The agent\'s own account or subscription';

  @override
  String get channelOfficialGroup => 'Official sign-in';

  @override
  String get channelCustomGroup => 'Custom and third-party channels';

  @override
  String get channelOauthSignedIn => 'Signed in';

  @override
  String get channelOauthMissing => 'Not signed in';

  @override
  String get channelOauthUnknown => 'Unknown';

  @override
  String get channelInUse => 'In use';

  @override
  String get channelTransportGateway => 'Gateway';

  @override
  String get channelTransportGatewayLong => 'Local gateway (recommended)';

  @override
  String get channelTransportDirect => 'Direct';

  @override
  String get channelTransportGatewayHint =>
      'Goes through the host\'s local gateway: translates between protocols, switches without a restart, can fail over';

  @override
  String get channelTransportDirectHint =>
      'Writes the address and key into the agent\'s own config; only agents that speak its protocol, and a switch needs a restart';

  @override
  String get channelTranslated => 'Translated';

  @override
  String get channelTranslatedNote => 'Translated by the local gateway';

  @override
  String get channelActions => 'More actions';

  @override
  String get channelEdit => 'Edit';

  @override
  String get channelProbe => 'Test speed';

  @override
  String get channelProbeHint => 'Whether it answers now, and how fast';

  @override
  String get channelProbeTitle => 'Test connection';

  @override
  String get channelProbeRun => 'Test';

  @override
  String get channelProbeIdle => 'Try it before saving';

  @override
  String get channelProbing => 'Connecting…';

  @override
  String get channelProbeOk => 'Connected';

  @override
  String get channelProbeChat => 'chat probe';

  @override
  String channelProbeModels(int count) {
    return '/models lists $count models';
  }

  @override
  String get channelProbeFailed => 'Couldn\'t connect';

  @override
  String channelAddForAgent(String agent) {
    return 'A provider\'s or relay\'s key gives $agent another route';
  }

  @override
  String get channelAgentNote =>
      'A gateway channel takes over from the next message; a direct one, or a switch from the official sign-in, needs running sessions restarted.';

  @override
  String get channelAgentSubtitle => 'The official sign-in or a channel below, one tap to switch';

  @override
  String get channelAllView => 'All channels';

  @override
  String get channelAccountsNote =>
      'Official sign-ins belong to each agent and can\'t be shared; tap an agent to see all its options.';

  @override
  String channelProtocolCount(int count) {
    return '$count protocols';
  }

  @override
  String get channelGateway => 'Local gateway';

  @override
  String get channelGatewayOff => 'Not running · starts when an agent uses a gateway channel';

  @override
  String channelGatewayRoutes(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count routes', one: '1 route');
    return '$_temp0';
  }

  @override
  String channelGatewayTranslated(int count) {
    return '$count translated';
  }

  @override
  String channelGatewayFailovers(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count failovers', one: '1 failover');
    return '$_temp0';
  }

  @override
  String channelGatewayRequests(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count requests', one: '1 request');
    return '$_temp0';
  }

  @override
  String get channelGatewayIdle => 'No agent has gone through the gateway yet';

  @override
  String channelSwitchedHot(String name) {
    return 'Switched to $name; takes effect from the next message';
  }

  @override
  String channelSwitchedNewChats(String name) {
    return 'Switched to $name for new chats';
  }

  @override
  String get channelRestartTitle => 'Running sessions are still on the old route';

  @override
  String channelRestartBody(String agent, String name) {
    return '$agent has sessions running. Restart them now to move them to “$name”, keeping their history and folder, or leave the switch to new chats.';
  }

  @override
  String get channelRestartLater => 'New chats only';

  @override
  String get channelRestartNow => 'Restart sessions now';

  @override
  String channelRestarted(String name) {
    return 'Sessions restarted on $name';
  }

  @override
  String get channelSavedRestartHint => 'Channel saved; running sessions use it once restarted';

  @override
  String get channelSheetTitle => 'Switch channel';

  @override
  String channelSheetTitleOf(String agent) {
    return 'What $agent runs on';
  }

  @override
  String get channelManage => 'Manage and add channels';

  @override
  String get channelCurrent => 'Channel';

  @override
  String channelCurrentLabel(String label) {
    return 'Channel: $label, tap to switch';
  }

  @override
  String get channelSlashLabel => 'Switch channel';

  @override
  String get channelSlashHint => 'Switch between the official sign-in and custom channels';

  @override
  String get channelSignInRow => 'Custom channel / API key';

  @override
  String get channelSignInRowHint =>
      'A relay, an aggregator or your own key, switchable with the official sign-in any time';

  @override
  String get channelPreset => 'Presets';

  @override
  String get channelPresetHint => 'One tap fills the address and models; everything stays editable';

  @override
  String get channelNote => 'Note (optional)';

  @override
  String get channelNoteHint => 'e.g. work account, pay as you go';

  @override
  String get channelEndpoints => 'Endpoints';

  @override
  String channelEndpointOf(String protocol) {
    return '$protocol endpoint';
  }

  @override
  String get channelEndpointAdd => 'Add another protocol';

  @override
  String get channelEndpointAddHint => 'An aggregator can answer on several protocols; one key serves every agent';

  @override
  String get channelModelsHint => 'Fetch them from the provider, or add them by hand below';

  @override
  String get channelModelsFetch => 'Fetch models';

  @override
  String get channelModelsEmpty => 'No models yet';

  @override
  String get channelModelTypeHint => 'Type a model name and press Enter';

  @override
  String get channelModelAdd => 'Add model';

  @override
  String get channelModelsMissing => 'At least one model: fetch or add one';

  @override
  String get channelNeedsAddressAndKey => 'Fill in the endpoint and key first';

  @override
  String get channelAdvanced => 'Advanced';

  @override
  String get channelAdvancedHint => 'Connection, model tiers, auth header, failover, headers';

  @override
  String get channelTransport => 'Connection';

  @override
  String get channelSlots => 'Model tiers (Claude Code)';

  @override
  String get channelSlotsHint => 'The model Claude Code gets per tier; empty uses the default';

  @override
  String get channelSlotSubagent => 'Subagent';

  @override
  String get channelSlotFast => 'Fast';

  @override
  String get channelOauthFromFile => 'Signed in through a local credentials file';

  @override
  String get channelOauthFromEnv => 'Token from an environment variable';

  @override
  String get channelOauthFromKeychain => 'Credentials in the system keychain';

  @override
  String get channelOauthFromCli => 'As the CLI reports it';

  @override
  String get channelKeyLost => 'The host no longer has this channel\'s key; enter it again';

  @override
  String get channelKeyLostShort => 'API key missing';

  @override
  String get channelAuthHeader => 'Auth header';

  @override
  String get channelAuthAuto => 'Auto';

  @override
  String get channelFallback => 'Failover';

  @override
  String channelFallbackHint(int count) {
    return 'When this one fails the gateway tries these in turn, up to $count';
  }

  @override
  String get channelHeaders => 'Custom headers';

  @override
  String get channelHeadersHint => 'Sent to the provider with every request';

  @override
  String get channelExtraEnv => 'Extra environment';

  @override
  String get channelExtraEnvHint => 'Added when a custom ACP or CLI agent starts';

  @override
  String get channelPairAdd => 'Add';

  @override
  String get channelPairValue => 'value';

  @override
  String get channelUsers => 'Use for these agents';

  @override
  String get channelUsersNote =>
      'New chats of the agents switched on run on this channel; through the gateway, agents of another protocol can use it too.';

  @override
  String get agentSendSteer => 'Steering';

  @override
  String get agentQueued => 'Queued';

  @override
  String agentCompactedTokens(int before, int after) {
    return 'Compacted: $before → $after tokens';
  }

  @override
  String get agentPlansTitle => 'Plans';

  @override
  String get agentPlanOpen => 'Awaiting approval';

  @override
  String get agentRelaysTitle => 'Messages between agents';

  @override
  String get agentRelayMain => 'Main agent';

  @override
  String get agentRelaySent => 'Sent';

  @override
  String get agentRelayDelivered => 'Delivered';

  @override
  String get agentRelayHeld => 'Held';

  @override
  String get agentRelayRefused => 'Refused';

  @override
  String get agentRelayExpired => 'Expired';

  @override
  String get agentGoalPause => 'Pause';

  @override
  String get agentLaneEarlier => 'Earlier';

  @override
  String get agentMcpReconnect => 'Reconnect';

  @override
  String get agentMcpEnable => 'Turn on';

  @override
  String get agentMcpDisable => 'Turn off';

  @override
  String agentMcpActionFailed(String reason) {
    return 'That did not work: $reason';
  }

  @override
  String get agentContextTools => 'Tools';

  @override
  String get agentContextDetail => 'Details';

  @override
  String agentContextMore(int count) {
    return '$count more';
  }

  @override
  String get agentRunningHintQueue => 'Working · your message will wait';

  @override
  String get agentRunningHintInterrupt => 'Working · sending interrupts it';

  @override
  String get agentRunningHintBusy => 'Working · hold send to interrupt';

  @override
  String get agentPlanReviewTitle => 'Plan ready for review';

  @override
  String get agentPlanReviewExpand => 'Show the whole plan';

  @override
  String get agentPlanReviewCollapse => 'Collapse';

  @override
  String get agentPlanReviewNoteHint => 'What to change (optional)';

  @override
  String get agentPlanReviewSendNote => 'Keep planning';

  @override
  String get agentAuthTitle => 'Sign-in needed';

  @override
  String get agentAuthOpenLink => 'Open sign-in page';

  @override
  String get agentAuthInputHint => 'Paste it here';

  @override
  String get agentAuthSubmit => 'Submit';

  @override
  String get agentLaneTitle => 'Subagent';

  @override
  String get agentLaneRunning => 'Running';

  @override
  String get agentLaneDone => 'Done';

  @override
  String get agentLaneFailed => 'Failed';

  @override
  String get agentLaneCancelled => 'Stopped';

  @override
  String get agentLaneUnknown => 'Not started';

  @override
  String agentLaneTools(int count) {
    return '$count tool uses';
  }

  @override
  String agentLaneTokens(int count) {
    return '$count tokens';
  }

  @override
  String get agentSlashNewHint => 'Start a new conversation; the current one stays on the Host';

  @override
  String get agentSlashLoginHint => 'Sign this agent in to its account';

  @override
  String get agentSlashClearLabel => 'Clear';

  @override
  String get agentSlashLoginLabel => 'Sign in';

  @override
  String get agentSlashModeHint => 'Switch this agent\'s working mode';

  @override
  String get agentSlashInitLabel => 'Init';

  @override
  String get agentSlashInitHint => 'Have the agent read the project and write notes for itself';

  @override
  String get agentSlashContextLabel => 'Context';

  @override
  String get agentSlashContextHint => 'See how much context is used';

  @override
  String get agentHandoffTitle => 'Continue in another agent';

  @override
  String get agentHandoffIntro =>
      'Pick the agent that takes over. You\'ll see what goes along, and nothing is sent until you confirm.';

  @override
  String get agentHandoffNone => 'No other agent is ready on this Host yet.';

  @override
  String agentHandoffTo(String name) {
    return 'Hand over to $name';
  }

  @override
  String get agentHandoffPreview =>
      'This goes into the new chat\'s composer as the first message; edit it before sending if you like.';

  @override
  String agentHandoffStart(String name) {
    return 'Start in $name';
  }

  @override
  String get agentHandoffBack => 'Pick another';

  @override
  String get agentHandoffFailed => 'Couldn\'t read this session\'s log. Try again in a moment.';

  @override
  String agentHandoffLead(String source) {
    return 'We got partway through this in $source; please carry on. Here is what that session recorded, as is:';
  }

  @override
  String get agentHandoffGoal => 'Goal: ';

  @override
  String get agentHandoffAsked => 'What I asked for:';

  @override
  String get agentHandoffDone => 'Done:';

  @override
  String get agentHandoffTodo => 'Still to do:';

  @override
  String get agentHandoffFiles => 'Files changed:';

  @override
  String get agentHandoffChecks => 'Commands run:';

  @override
  String agentHandoffExit(int code) {
    return 'exit code $code';
  }

  @override
  String get agentHandoffAsk => 'First look at where things stand, then tell me how you plan to continue.';

  @override
  String get agentAlreadyAllowed => 'Already allowed on another device';

  @override
  String get agentAlreadyRefused => 'Already declined on another device';

  @override
  String get agentControlModel => 'Model';

  @override
  String get agentControlMode => 'Permissions';

  @override
  String agentControlModeSemantics(String mode) {
    return 'Permissions: $mode';
  }

  @override
  String get agentControlModeDefault => 'Asks before editing files or running commands';

  @override
  String get agentControlModeAcceptEdits => 'Accepts file edits, still asks for everything else';

  @override
  String get agentControlModePlan => 'Read-only: proposes a plan and acts once you agree';

  @override
  String get agentControlModeAuto => 'Decides what is safe to run, asks when unsure';

  @override
  String get agentControlModeDontAsk => 'Denies anything not allowed in advance instead of asking';

  @override
  String get agentControlModeBypass => 'Skips every permission check; use with care';

  @override
  String get agentControlModeReadOnly => 'Reads files; commands and changes need your approval';

  @override
  String get agentControlModeWorkspace => 'Edits the workspace, asks before going outside it or online';

  @override
  String get agentControlModeFullAccess => 'No sandbox and no approvals; use with care';

  @override
  String get agentControlModeCodexPlan => 'Researches and plans first, keeping the current permissions';

  @override
  String get agentControlModeCustom => 'Uses the sandbox and approval settings from its config';

  @override
  String get agentControlModeCodexPhone =>
      'No sandbox on phone, so commands still ask; pick Full access to skip prompts';

  @override
  String get agentControlModeAsleepHint => 'This chat is asleep — applies to this chat when it resumes';

  @override
  String get agentControlModeSyntheticNote =>
      'Host-side auto-approval is active; questions and plan reviews still ask you.';

  @override
  String get agentControlModeResetBypass => 'Turn off bypass';

  @override
  String get agentControlCompact => 'Compact context';

  @override
  String get agentControlCompactHint => 'Summarizes earlier messages to free up room';

  @override
  String get agentControlCompactTitle => 'Compact the context?';

  @override
  String get agentControlCompactBody =>
      'Earlier messages are replaced by a summary; from then on the model sees only the summary.';

  @override
  String get agentControlCompactConfirm => 'Compact';

  @override
  String get agentControlCompacting => 'Compacting context…';

  @override
  String get agentControlLimits => 'Usage limits';

  @override
  String get agentControlWindowFiveHour => '5-hour';

  @override
  String get agentControlWindowWeekly => 'Weekly';

  @override
  String get agentControlWindowWeeklyOpus => 'Weekly · Opus';

  @override
  String get agentControlWindowWeeklySonnet => 'Weekly · Sonnet';

  @override
  String agentControlLimitResets(String time) {
    return 'Resets $time';
  }

  @override
  String agentControlLimitUsed(String window, String percent) {
    return '$window limit $percent used';
  }

  @override
  String agentControlLimitReached(String window) {
    return '$window limit reached';
  }

  @override
  String get agentControlCost => 'Session cost';

  @override
  String get agentControlAccount => 'Account';

  @override
  String get agentControlAccountLoading => 'Loading account…';

  @override
  String get agentControlAccountUnavailable => 'Account details unavailable';

  @override
  String get agentControlAccountOrganization => 'Organization';

  @override
  String get agentControlAccountPlan => 'Plan';

  @override
  String get agentControlAccountProvider => 'Provider';

  @override
  String get agentControlAccountSignIn => 'Signed in via';

  @override
  String get agentControlAccountApiKey => 'API key from';

  @override
  String agentControlInit(String file) {
    return 'Generate $file';
  }

  @override
  String get agentControlTasks => 'Background tasks';

  @override
  String agentControlTasksRunning(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count background tasks running',
      one: '1 background task running',
    );
    return '$_temp0';
  }

  @override
  String agentControlTasksEnded(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count background tasks finished',
      one: '1 background task finished',
    );
    return '$_temp0';
  }

  @override
  String get agentControlTaskPending => 'Waiting';

  @override
  String agentControlGoalBudget(String used, String budget) {
    return '$used of $budget tokens used';
  }

  @override
  String get agentControlQueuedDropped => 'Not delivered';

  @override
  String get agentControlResend => 'Resend';

  @override
  String get agentAccountViaKey => 'API key';

  @override
  String agentAccountViaKeyNamed(String name) {
    return 'API key · $name';
  }

  @override
  String get agentAccountViaAccount => 'Account sign-in';

  @override
  String get agentContextSystemPrompt => 'System prompt';

  @override
  String get agentContextSystemTools => 'System tools';

  @override
  String get agentContextMcpTools => 'MCP tools';

  @override
  String get agentContextCustomAgents => 'Custom agents';

  @override
  String get agentContextMemoryFiles => 'Memory files';

  @override
  String get agentContextSkills => 'Skills';

  @override
  String get agentContextMessages => 'Messages';

  @override
  String get agentContextAutocompact => 'Autocompact buffer';

  @override
  String get agentContextFree => 'Free space';

  @override
  String agentContextDeferred(String name) {
    return '$name (loaded on demand)';
  }

  @override
  String get agentModelDefault => 'Default model';

  @override
  String agentModelLater(String name) {
    return 'Once you\'ve had a chat with $name, its models and thinking levels show here. Until then, new chats use its own defaults.';
  }

  @override
  String agentModelOwn(String name) {
    return '$name offers no models to pick here; it uses its own settings.';
  }

  @override
  String agentImagesUnsupported(String name) {
    return 'This chat with $name can\'t take pictures';
  }

  @override
  String get agentImagesTooLarge => 'Too many large pictures to send at once. Try fewer.';

  @override
  String get agentCustomTitle => 'Custom agents';

  @override
  String get agentCustomIntro => 'Any command-line agent that speaks ACP can be added. It runs on this host.';

  @override
  String get agentCustomEmpty => 'No custom agents yet';

  @override
  String get agentCustomAdd => 'Add agent';

  @override
  String get agentCustomAdding => 'Adding…';

  @override
  String get agentCustomLoadFailed => 'Couldn\'t load custom agents';

  @override
  String get agentCustomPresets => 'Common';

  @override
  String get agentCustomCommand => 'Command';

  @override
  String get agentCustomCommandHelper => 'Runs on the host. Install it there first.';

  @override
  String get agentCustomRuns => 'Runs';

  @override
  String get agentCustomCopyCommand => 'Copy command';

  @override
  String agentCustomRemoveTitle(String name) {
    return 'Remove “$name”?';
  }

  @override
  String get agentCustomRemoveBody => 'It only leaves this host\'s agent list. The program stays installed.';

  @override
  String agentCustomRemoveFailed(String detail) {
    return 'Couldn\'t remove: $detail';
  }

  @override
  String get agentCustomEntryHint => 'Add any command-line agent that speaks ACP';

  @override
  String get agentHostUse => 'Run agents on this computer';

  @override
  String get agentHostUseHint =>
      'Claude, Codex and others work on the computer itself and carry on when the phone disconnects';

  @override
  String get agentHostTitle => 'Agent service on the computer';

  @override
  String get agentHostInstalling => 'Installing on the computer…';

  @override
  String get agentHostStarting => 'Starting…';

  @override
  String get agentHostStopping => 'Stopping…';

  @override
  String get agentHostRemoving => 'Removing…';

  @override
  String agentHostRunning(String version) {
    return 'Running · $version';
  }

  @override
  String get agentHostUpdating => 'A new version is ready and takes over when agents are idle';

  @override
  String agentHostRolledBack(String version) {
    return 'The new version did not start; still on $version';
  }

  @override
  String get agentHostAutostart => 'Start with the computer';

  @override
  String get agentHostAutostartHint => 'Runs by itself after a restart';

  @override
  String get agentHostAutostartLogin => 'Starts when you sign in to the computer, stops when you sign out';

  @override
  String get agentHostAutostartUnsupported => 'This computer can’t start it automatically';

  @override
  String get agentHostAutoUpdate => 'Update automatically';

  @override
  String get agentHostAutoUpdateHint => 'Follows DSH Pocket; switches over when agents are idle';

  @override
  String get agentHostRemove => 'Remove from the computer';

  @override
  String get agentHostRemoveTitle => 'Remove the agent service from the computer?';

  @override
  String get agentHostRemoveBody =>
      'Running agents stop, and the program and automatic start are deleted. Conversations, channels and settings stay on the computer.';

  @override
  String get agentHostRemoveAction => 'Remove';

  @override
  String get agentHostStopTitle => 'Stop the agents on the computer?';

  @override
  String get agentHostStopBody => 'An agent is still working, and this turn won’t finish. The conversation is kept.';

  @override
  String get agentHostStopAction => 'Stop';

  @override
  String get agentHostNoNode => 'Node.js was not found on the computer. Install version 22 or newer and try again';

  @override
  String agentHostOldNode(String version) {
    return 'The computer has Node.js $version; version 22 or newer is needed';
  }

  @override
  String get agentHostNoShell => 'Commands can’t run on the computer';

  @override
  String get agentHostFailed => 'The agent service could not run on the computer';

  @override
  String agentHostChangeFailed(String reason) {
    return 'Couldn’t change it: $reason';
  }

  @override
  String get agentInventoryGroup => 'Extensions & instructions';

  @override
  String get agentInventoryMcp => 'MCP servers';

  @override
  String get agentInventorySkills => 'Skills & subagents';

  @override
  String get agentInventoryInstructions => 'Instruction files';

  @override
  String get agentInventoryAll => 'MCP servers, skills and instruction files';

  @override
  String get agentInventoryLater => 'Shown after a conversation';

  @override
  String get agentInventoryUpdateHost => 'Update the host';

  @override
  String get agentInventoryUpdateHostHint => 'Shown once DSH Pocket on the host is updated';

  @override
  String get agentInventoryFailed => 'Couldn\'t read';

  @override
  String agentInventoryCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count');
    return '$_temp0';
  }

  @override
  String get agentInventoryNone => 'None';

  @override
  String get agentInventoryNoMcp => 'No MCP servers connected';

  @override
  String get agentInventoryNoSkills => 'No skills or subagents';

  @override
  String get agentInventoryNoInstructions => 'No instruction files';

  @override
  String agentInventoryNote(String name) {
    return 'What $name loaded in this conversation.';
  }

  @override
  String get agentMcpConnected => 'Connected';

  @override
  String get agentMcpFailed => 'Failed';

  @override
  String get agentMcpPending => 'Connecting';

  @override
  String get agentMcpNeedsAuth => 'Needs sign-in';

  @override
  String get agentMcpDisabled => 'Off';

  @override
  String agentMcpTools(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tools', one: '1 tool');
    return '$_temp0';
  }

  @override
  String get agentScopeProject => 'Project';

  @override
  String get agentScopeUser => 'User';

  @override
  String get agentScopeLocal => 'Local';

  @override
  String get agentInstructionNew => 'Not there yet; saving creates it';

  @override
  String get agentInstructionPlaceholder => 'Notes for the agent, like how to build and the conventions';

  @override
  String get agentInstructionLoadFailed => 'Couldn\'t read this file';

  @override
  String agentInstructionSaveFailed(String error) {
    return 'Couldn\'t save: $error';
  }

  @override
  String get agentInventoryCliManaged => 'Managed by the CLI; not reported over ACP';

  @override
  String get agentInventoryMcpClientOnly =>
      'Only client-supplied MCP servers are shown; ACP does not report their status';

  @override
  String get agentInventoryMcpStatusUnreported => 'Status not reported by ACP';

  @override
  String get peersToolList => 'See who is here';

  @override
  String get peersToolSend => 'Message an agent';

  @override
  String get peersToolWait => 'Wait for an answer';

  @override
  String get peersToolRead => 'Read a conversation';

  @override
  String peersAsk(String agent) {
    return 'Ask $agent';
  }

  @override
  String peersTell(String agent) {
    return 'Note to $agent';
  }

  @override
  String get peersReply => 'Answer';

  @override
  String get peersWithdraw => 'Withdraw the ask';

  @override
  String get peersAsks => 'asks';

  @override
  String get peersAnswers => 'answers';

  @override
  String get peersNotes => 'left a note';

  @override
  String get peersSilent => 'did not answer';

  @override
  String peersTalk(String agents) {
    return 'With $agents';
  }

  @override
  String peersWaiting(String agents) {
    return 'Waiting for $agents';
  }

  @override
  String peersSays(String agent, String text) {
    return '$agent: $text';
  }

  @override
  String peersReplyTo(String agent) {
    return 'answers $agent';
  }

  @override
  String peersCut(int count, String agent) {
    final intl.NumberFormat countNumberFormat = intl.NumberFormat.decimalPattern(localeName);
    final String countString = countNumberFormat.format(count);

    return '$countString more characters in $agent’s conversation';
  }

  @override
  String peersWhole(int count) {
    final intl.NumberFormat countNumberFormat = intl.NumberFormat.decimalPattern(localeName);
    final String countString = countNumberFormat.format(count);

    return 'Read it all · $countString characters';
  }

  @override
  String get peersWorkOpen => 'Opened a room';

  @override
  String get peersWorkDone => 'Finished a task';

  @override
  String get peersWorkAsk => 'Asks you';

  @override
  String get peersWorkDrop => 'Gave a task back';

  @override
  String get peersWorkTake => 'Took a task';

  @override
  String get peersWorkAdd => 'Listed tasks';

  @override
  String get peersWorkStep => 'Reported progress';

  @override
  String get peersWorkLook => 'Looked at the room';

  @override
  String get agentSettingsTitle => 'Agent settings';

  @override
  String get agentSettingsEntryHint => 'Sign-in, API keys and new chat defaults';

  @override
  String get agentSettingsSignInGroup => 'Account and sign-in';

  @override
  String get agentSettingsSignIn => 'Sign-in';

  @override
  String get agentSettingsApi => 'API keys';

  @override
  String agentSettingsKeysSaved(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count keys saved', one: '1 key saved');
    return '$_temp0';
  }

  @override
  String get agentSettingsDefaults => 'New chat defaults';

  @override
  String get agentSettingsDefaultsUnknown => 'Model, thinking and permissions';

  @override
  String get agentSettingsDefaultsLater => 'Available after your first chat';

  @override
  String agentSettingsDefaultsHint(String name) {
    return 'Only new chats start with these; “Default” leaves it to $name.';
  }

  @override
  String agentSettingsDefaultChoice(String name) {
    return 'Whatever $name uses';
  }

  @override
  String get agentSettingsUpdate => 'Update';

  @override
  String get agentSettingsUpdateHint => 'This version is too old; update to the one DSH Pocket supports';

  @override
  String get agentSettingsUpdating => 'Updating…';

  @override
  String get agentSettingsInstall => 'Install';

  @override
  String agentSettingsUpdateUnsupported(String name) {
    return '$name can\'t be updated automatically on this host';
  }

  @override
  String get agentSettingsGone => 'This host doesn\'t have this agent anymore';

  @override
  String get agentSettingsUnavailable => 'This host can\'t run external agents';

  @override
  String get agentSignInAccount => 'Signed in with an account';

  @override
  String get agentSignInMissing => 'Not signed in';

  @override
  String get agentSignInUnknown => 'It asks in the chat if it needs you to sign in';

  @override
  String get agentSignInMethods => 'How it signs in';

  @override
  String agentSignInRunOnHost(String command) {
    return 'Run $command on the host';
  }

  @override
  String get agentSignInSwitchAccount => 'Switch account';

  @override
  String get agentSignInSwitchCodex => 'Signs out first, then in again in your browser';

  @override
  String get agentSignInSwitchTitle => 'Switch accounts?';

  @override
  String agentSignInSwitchBody(String name) {
    return '$name signs out of the current account first; until the new one is in, it has no account on the host.';
  }

  @override
  String get agentSignInSwitchConfirm => 'Switch';

  @override
  String get agentSignInSwitchOnHost =>
      'Run this command in a terminal on the host and sign in with the other account.';

  @override
  String get agentSignInTerminal => 'Sign in from a terminal on the host';

  @override
  String get agentSignInTerminalOnce => 'Once is enough for every chat after';

  @override
  String agentSignInTerminalHint(String name) {
    return '$name signs in on the host only: run this command in a terminal there, follow its prompts, then start a chat.';
  }

  @override
  String get agentSignInGoogle => 'Sign in with Google';

  @override
  String get agentSignInGoogleHint => 'Sign in in the browser, then bring the code back';

  @override
  String get agentSignInGooglePaste =>
      'Sign in in the browser, copy the authorization code the page shows, and come back here';

  @override
  String get agentSignInGoogleCode => 'Authorization code or callback URL';

  @override
  String get agentSignInGoogleReopen => 'Open the browser again';

  @override
  String get agentSignInGoogleCodeInvalid =>
      'That doesn\'t look like the code. Copy the one on the page and try again.';

  @override
  String get agentSignInTerminalRun => 'Run this command in a terminal on the host and follow its prompts.';

  @override
  String get agentSignInDetails => 'Details';

  @override
  String get agentSignInBackToAccount => 'Back to the account';

  @override
  String agentSignInBackToAccountHint(String name) {
    return 'New chats use $name\'s own sign-in';
  }

  @override
  String get agentSignInUsesAccount => 'New chats will use the account';

  @override
  String get agentApiKeysSaved => 'Saved keys';

  @override
  String get agentApiKeysAdd => 'Add an API key';

  @override
  String get agentApiKeysEdit => 'Edit API key';

  @override
  String agentApiKeysUses(String name) {
    return 'New chats use $name';
  }

  @override
  String get agentApiKeysLoadFailed => 'Couldn\'t read the saved keys';

  @override
  String get agentApiKeysUnsupported => 'This host doesn\'t take API keys yet. Update DSH Pocket there and try again.';

  @override
  String get agentsTitle => 'Agents';

  @override
  String agentsReady(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count ready', one: '1 ready');
    return '$_temp0';
  }

  @override
  String get agentsInUse => 'In use';

  @override
  String get agentsUse => 'Chat with it';

  @override
  String get agentsNote => 'Coding agents run on this host, each on its own account or API key.';

  @override
  String get agentsManage => 'Manage agents';

  @override
  String get agentsManageHint => 'Install, sign in, API keys and defaults';

  @override
  String agentsInstallHint(String name) {
    return 'Install $name on this host';
  }

  @override
  String get agentSignInClaude => 'Sign in with a Claude account';

  @override
  String get agentSignInCode => 'Authorization code';

  @override
  String get agentSignInSwitchPaste => 'Sign in to another account in the browser';

  @override
  String get agentModeAcceptEdits => 'Accept edits';

  @override
  String get agentModePlan => 'Plan mode';

  @override
  String get agentModeBypass => 'Bypass permissions';

  @override
  String get agentModeReadOnly => 'Read only';

  @override
  String get agentModeAuto => 'Auto';

  @override
  String get agentModeFullAccess => 'Full access';

  @override
  String get agentControlModeAgyDefault => 'Edits files on its own; asks before running commands';

  @override
  String get agentControlModeAgyAuto => 'Does most things on its own; still asks before what can\'t be undone';

  @override
  String get agentSettingsDefaultsUnknownModels => 'Model and thinking depth';

  @override
  String get agentsAfterInstall =>
      'After installing, return here to sign in and choose the model and permissions for new chats.';

  @override
  String get agentDetectionTimeout => 'Detection timed out';

  @override
  String get agentNotChecked => 'Not checked';

  @override
  String get agentRepairInstall => 'Repair installation';

  @override
  String get agentRepairPiHint => 'Reinstall Pi and its ACP adapter while keeping accounts, settings and sessions.';

  @override
  String get agentCheckAgain => 'Check again';

  @override
  String get agentDetectionTimeoutHint =>
      'Detection timed out. The agent may already be installed. Check again before installing it manually.';

  @override
  String get agentManualSetup => 'Install manually';

  @override
  String get agentManualSetupHint => 'Only if it is not installed';

  @override
  String get agentAuthUnverified => 'Check your sign-in status in the terminal';

  @override
  String get agentProviderPickerHint =>
      'Press Enter in the terminal, choose a provider, and follow the sign-in prompts.';

  @override
  String get agentInteractiveAuthHint =>
      'Press Enter in the terminal and follow the sign-in prompts. If a chat opens, type /auth there to choose a sign-in method.';

  @override
  String get agentsPick => 'Choose an agent';

  @override
  String get agentLiveTitle => 'Running now';

  @override
  String get agentLiveWaiting => 'Waiting for you';

  @override
  String get agentLiveIdle => 'Idle';

  @override
  String get agentLiveEnd => 'End';

  @override
  String get agentLiveEndAll => 'End all';

  @override
  String get agentLiveEndSession => 'End session';

  @override
  String get agentLiveEndTitle => 'End this session?';

  @override
  String agentLiveEndAllTitle(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'End these $count sessions?',
      one: 'End this session?',
    );
    return '$_temp0';
  }

  @override
  String get agentLiveEndBody =>
      'It is still working; ending it leaves this turn unfinished. The conversation stays, and a later message picks it up again.';

  @override
  String agentLiveEndFailed(String detail) {
    return 'Couldn\'t end it: $detail';
  }

  @override
  String get agentLiveNote =>
      'An agent starts only when a chat needs it and ends itself after idling a while. Its conversation stays; a later message picks it up again.';

  @override
  String get terminalOpenFailed => 'The terminal can\'t be opened right now';

  @override
  String get terminalRunThere => 'Run in the terminal';

  @override
  String get terminalCommandHint => 'Open the terminal in this chat\'s folder';

  @override
  String agentLiveIdleFor(int minutes) {
    String _temp0 = intl.Intl.pluralLogic(minutes, locale: localeName, other: 'Idle $minutes min', one: 'Idle 1 min');
    return '$_temp0';
  }

  @override
  String get agentLimitsTitle => 'Running and ending';

  @override
  String get agentLimitsIdle => 'End after idling for';

  @override
  String get agentLimitsIdleNow => 'At once';

  @override
  String agentLimitsIdleMinutes(int minutes) {
    String _temp0 = intl.Intl.pluralLogic(minutes, locale: localeName, other: '$minutes minutes', one: '1 minute');
    return '$_temp0';
  }

  @override
  String get agentLimitsMax => 'Running together, at most';

  @override
  String get agentLimitsNote =>
      'Only a session that is idle and not open anywhere is ended; one that is working or waiting for you is not.';

  @override
  String agentLimitsFailed(String detail) {
    return 'Couldn\'t change it: $detail';
  }

  @override
  String get agentSlashGroupApp => 'App';

  @override
  String get agentSlashModelHint => 'Change the model and thinking depth';

  @override
  String get agentSlashDetailsLabel => 'Details';

  @override
  String get agentSlashDetailsHint => 'Progress, subagents and changes';

  @override
  String get agentSlashHistoryHint => 'Pick up a past session';

  @override
  String get agentCmdCost => 'Cost';

  @override
  String get agentCmdCostHint => 'What this session has cost';

  @override
  String get agentCmdUsage => 'Usage';

  @override
  String get agentCmdUsageHint => 'How much of your quota is used';

  @override
  String get agentCmdReview => 'Review';

  @override
  String get agentCmdReviewHint => 'Review changes and find problems';

  @override
  String get agentCmdSecurityReview => 'Security review';

  @override
  String get agentCmdSecurityReviewHint => 'Check changes for security issues';

  @override
  String get agentCmdPrComments => 'PR comments';

  @override
  String get agentCmdPrCommentsHint => 'Read a pull request\'s comments';

  @override
  String get agentCmdMcp => 'MCP';

  @override
  String get agentCmdMcpHint => 'See the connected MCP servers';

  @override
  String get agentCmdAgents => 'Subagents';

  @override
  String get agentCmdAgentsHint => 'See the subagents it sent out';

  @override
  String get agentCmdMemory => 'Memory';

  @override
  String get agentCmdMemoryHint => 'Edit its standing instructions';

  @override
  String get agentCmdTodos => 'To-dos';

  @override
  String get agentCmdTodosHint => 'See the current to-do list';

  @override
  String get agentCmdExport => 'Export';

  @override
  String get agentCmdExportHint => 'Export this conversation as text';

  @override
  String get agentCmdHooks => 'Hooks';

  @override
  String get agentCmdHooksHint => 'Commands that run around tool calls';

  @override
  String get agentCmdPlugin => 'Plugins';

  @override
  String get agentCmdPluginHint => 'Install and manage plugins';

  @override
  String get agentCmdAddDir => 'Add folder';

  @override
  String get agentCmdAddDirHint => 'Give it another folder to work in';

  @override
  String get agentCmdDiff => 'Changes';

  @override
  String get agentCmdDiffHint => 'See uncommitted changes in the workspace';

  @override
  String get agentCmdPlan => 'Plan';

  @override
  String get agentCmdPlanHint => 'Plan first, then do';

  @override
  String get agentCmdMention => 'Mention a file';

  @override
  String get agentCmdMentionHint => 'Bring a file into the conversation';

  @override
  String get agentCmdUndo => 'Undo';

  @override
  String get agentCmdUndoHint => 'Undo the last turn\'s changes';

  @override
  String get agentCmdGoal => 'Goal';

  @override
  String get agentCmdGoalHint => 'Set a goal and keep at it until done';

  @override
  String get agentCmdSchedule => 'Schedule';

  @override
  String get agentCmdScheduleHint => 'Schedule a task';

  @override
  String get agentCmdBrowser => 'Browser';

  @override
  String get agentCmdBrowserHint => 'Open and read web pages in a browser';

  @override
  String get terminalAgentControl => 'Agent control · typing takes over';

  @override
  String get terminalUserControl => 'You control this agent terminal';

  @override
  String get terminalSandboxReadOnly => 'Read-only';

  @override
  String get terminalSandboxWorkspace => 'Workspace write';

  @override
  String get terminalSandboxFull => 'Full access';

  @override
  String get agentWelcomeStarting => 'Starting…';

  @override
  String get agentIntroClaude => 'A coding agent powered by Claude';

  @override
  String get agentIntroCodex => 'OpenAI\'s coding agent';

  @override
  String get agentIntroAgy => 'Google\'s coding agent';

  @override
  String get agentIntroPi => 'A lightweight open-source coding agent';

  @override
  String get agentTipDetails => 'Tap the title at the top for progress, subagents and changes';

  @override
  String get agentTipHistory => 'Past sessions are in the sidebar; tap one to pick it up';

  @override
  String get agentSuggestExplain => 'Explain this project';

  @override
  String get agentSuggestExplainHint => 'How it\'s built and run';

  @override
  String get agentSuggestExplainPrompt =>
      'Read the project in this folder and explain what it does, how the code is organized, where it starts, and how to run it locally.';

  @override
  String get agentSuggestFix => 'Find and fix a bug';

  @override
  String get agentSuggestFixHint => 'Reproduce, fix, verify';

  @override
  String get agentSuggestFixPrompt =>
      'Find a real bug in this project: show how to reproduce it, fix it, then run the relevant tests or checks to confirm it is fixed.';

  @override
  String get agentSuggestTests => 'Add tests';

  @override
  String get agentSuggestTestsHint => 'Where they\'re missing';

  @override
  String get agentSuggestTestsPrompt =>
      'Find the most important logic in this project that has the fewest tests, add tests for it, and make them pass.';

  @override
  String get agentSuggestChanges => 'Review changes';

  @override
  String get agentSuggestChangesHint => 'Commits and local edits';

  @override
  String get agentSuggestChangesPrompt =>
      'Look at this repository\'s recent commits and uncommitted changes, sum up what is being worked on, and point out any obvious problems.';

  @override
  String get alpha4NoPatchHunks => 'The engine confirmed this file operation without a line diff.';

  @override
  String get alpha4SomePatchHunks => 'Some confirmed file operations have no line diff.';

  @override
  String get alpha4PatchAdded => 'Added';

  @override
  String get alpha4PatchDeleted => 'Deleted';

  @override
  String get alpha4PatchUpdated => 'Modified';

  @override
  String get alpha4ChildReceipt => 'Subagent report';

  @override
  String get androidShellTitle => 'Android Shell';

  @override
  String get androidShellEntryHint => 'Separate system-command channel, off by default';

  @override
  String get androidShellSubtitle =>
      'Run Android system commands on this phone via Shizuku or self-ADB (separate from Ubuntu bash).';

  @override
  String get androidShellEnable => 'Allow Android Shell';

  @override
  String get androidShellEnableHint =>
      'Independent of non-disruptive mode and screen confirmation.\n\nOnly adds an Android command channel; Ubuntu tools like bash and run_code keep working side by side.';

  @override
  String get androidShellConfirmationNote =>
      'Every command needs confirmation and may change system settings and files.';

  @override
  String get androidShellMasterOff => 'Turn on Phone control on the previous page first.';

  @override
  String get androidShellRiskTitle => 'Allow Android system commands?';

  @override
  String get androidShellRiskBody =>
      'Runs with the channel\'s actual UID and can modify apps, settings, and shared files—screen app rules can\'t fully block it.\n\nEvery command still needs native approval. Only allow commands you trust.';

  @override
  String get androidShellRiskAction => 'Allow Android Shell';

  @override
  String get androidShellBackend => 'Connection method';

  @override
  String get androidShellDetails => 'Details';

  @override
  String get androidShellReady => 'Connected';

  @override
  String get androidShellShizukuHint =>
      'Uses a running Shizuku (requires separate authorization). Doesn\'t need Android 14, accessibility, or non-disruptive mode.';

  @override
  String get androidShellAdb => 'Self-ADB';

  @override
  String get androidShellAdbHint =>
      'Connects to this phone\'s wireless debugging with the app\'s private ADB identity only.';

  @override
  String get androidShellInstalled => 'Shizuku installed';

  @override
  String get androidShellRunning => 'Shizuku running';

  @override
  String get androidShellGranted => 'Shizuku authorized';

  @override
  String get androidShellPaired => 'ADB paired';

  @override
  String get androidShellConnected => 'ADB connected';

  @override
  String get androidShellAuthorize => 'Request Shizuku authorization';

  @override
  String get androidShellAuthorizeHint =>
      'Install and start Shizuku first, then tap here to authorize dsh-Go. Opening or refreshing this page won\'t prompt.';

  @override
  String get androidShellStatus => 'Execution status';

  @override
  String get androidShellUid => 'Actual UID';

  @override
  String get androidShellUidUnknown => 'Not reported yet';

  @override
  String get androidShellRefresh => 'Refresh status';

  @override
  String get androidShellStop => 'Stop Android Shell';

  @override
  String get androidShellStopHint => 'Cancels running commands and stops Android Shell; screen control stays on.';

  @override
  String get androidShellPairingGuide =>
      'In Developer options → Wireless debugging, tap “Pair device with pairing code”. The code is one-time only—never saved or logged.';

  @override
  String get androidShellStartPairing => 'Open pairing guidance';

  @override
  String get androidShellPair => 'Enter pairing code';

  @override
  String get androidShellPairSubmit => 'Pair';

  @override
  String get androidShellPairCode => 'Six-digit pairing code';

  @override
  String get androidShellPairPort => 'Pairing port (optional)';

  @override
  String get androidShellPairPortHint =>
      'Port shown in the pairing dialog (not the main Wireless debugging port). Leave blank to auto-discover.';

  @override
  String get androidShellConnect => 'Connect ADB';

  @override
  String get androidShellConnectChannel => 'Connect selected channel';

  @override
  String get androidShellConnectPort => 'Connection port (optional)';

  @override
  String get androidShellConnectPortHint =>
      'Port under “IP address & port” on the Wireless debugging page (not the pairing port). Connects to this phone only; leave blank to auto-discover.';

  @override
  String androidShellErrorCode(String code) {
    return 'Error code: $code';
  }

  @override
  String androidShellLimits(int seconds, int bytes) {
    return 'Up to $seconds seconds and $bytes output bytes per command';
  }

  @override
  String get androidShellErrorDisabled => 'Android Shell is off.';

  @override
  String get androidShellErrorNotConnected => 'The selected channel is not connected.';

  @override
  String get androidShellErrorShizukuMissing => 'Install Shizuku first.';

  @override
  String get androidShellErrorShizukuStopped => 'Start Shizuku, then refresh the status.';

  @override
  String get androidShellErrorPermissionRequired => 'Explicit authorization in Shizuku is required.';

  @override
  String get androidShellErrorAdbNotPaired => 'Pair this phone with wireless debugging, then connect ADB.';

  @override
  String get androidShellErrorConnectFailed =>
      'Connection failed. Check the selected channel and wireless debugging port, then try again.';

  @override
  String get androidShellErrorIdentityChanged => 'The channel identity changed. Stop, then authorize or connect again.';

  @override
  String get androidShellErrorHelperStartFailed => 'The Android Shell helper failed to start. The command did not run.';

  @override
  String get androidShellErrorBusy => 'Another operation is in progress. Try again later or stop Android Shell.';

  @override
  String get androidShellErrorInvalidArguments =>
      'Invalid input: enter a 6-digit pairing code and a port from 1–65535.';

  @override
  String get androidShellErrorCancelled => 'The operation was cancelled.';

  @override
  String get androidShellErrorTimeout =>
      'The operation timed out. Verify its outcome first; never automatically retry a dispatched command.';

  @override
  String get androidShellErrorConfirmationDenied => 'The command was not approved.';

  @override
  String get androidShellErrorCleanupFailed =>
      'Cleanup didn\'t finish. Retry stopping before running any new commands.';

  @override
  String get androidShellErrorLocked => 'The phone is locked. Unlock it and retry.';

  @override
  String get androidShellErrorConfirmationUnavailable =>
      'Native confirmation cannot be shown. Return to the app and check notification permission.';

  @override
  String get androidShellErrorTransportLost =>
      'Channel disconnected. Check the outcome first—never auto-retry a sent command. Reconnect if needed.';

  @override
  String get androidShellErrorProtocolMismatch => 'This build doesn\'t support the Shell protocol. Update the app.';

  @override
  String get androidShellErrorNativeUnavailable => 'The Android Shell native module is unavailable in this build.';

  @override
  String get androidShellErrorInvalidResponse => 'No valid native status was received. Refresh or update the app.';

  @override
  String get androidShellErrorStopped => 'This round has ended or is paused. Turn it on again and retry.';

  @override
  String get androidShellErrorStopFailed => 'Stopping was not confirmed. Refresh the status and retry stopping.';

  @override
  String get androidShellErrorUnknown =>
      'The outcome could not be confirmed. Verify it first; never automatically retry a dispatched command.';

  @override
  String get androidBackgroundProtectionTitle => 'Enhanced background protection';

  @override
  String get androidBackgroundProtectionAudioHint =>
      'Plays silent audio in the background during local tasks. May use more battery.';

  @override
  String get androidBackgroundProtectionLocationHint =>
      'Uses coarse location to stay alive (never saved or sent); may use more battery. Turning off stops updates without revoking system permission.';

  @override
  String get androidBackgroundProtectionNeedsLocation =>
      'Location permission needed. Tap to allow it in app settings → Permissions.';

  @override
  String get androidBackgroundProtectionNeedsAlways =>
      'Background location isn’t active. Tap to set Location to “Allow all the time” in app settings.';

  @override
  String get backgroundProtectionDescription =>
      'Off by default. Runs only during background local tasks; the system may still pause them.';

  @override
  String get backgroundProtectionAudio => 'Silent audio protection';

  @override
  String get backgroundProtectionAudioHint =>
      'Plays silent audio during background tasks (uses more battery). Won’t interrupt recording, calls, or speech.';

  @override
  String get backgroundProtectionLocation => 'Background location protection';

  @override
  String get backgroundProtectionLocationHint =>
      'Requires “Always” location access (uses more battery and touches location privacy). Coordinates are never saved.';

  @override
  String get backgroundProtectionTask => 'Continuous task protection';

  @override
  String get backgroundProtectionTaskHint =>
      'Requests a system continuous task during local runs; availability depends on this build and system approval.';

  @override
  String get backgroundProtectionStatus => 'Current status';

  @override
  String get backgroundProtectionOff => 'Enhanced protection is off';

  @override
  String get backgroundProtectionReady => 'Ready. Starts automatically when a local task moves to the background.';

  @override
  String get backgroundProtectionAudioActive => 'Silent audio protection is running';

  @override
  String get backgroundProtectionLocationActive => 'Background location protection is running';

  @override
  String get backgroundProtectionBothActive => 'Silent audio and background location protection are running';

  @override
  String get backgroundProtectionTaskActive => 'System continuous task protection is running';

  @override
  String get backgroundProtectionLocationRestricted =>
      'Location is restricted by the system. Keep the app open or use a remote host.';

  @override
  String get backgroundProtectionNeedsAlways =>
      'Location protection isn’t active. Tap to set Location to “Always” in system settings.';

  @override
  String get backgroundProtectionLocationServicesOff => 'Location services are off. Tap to check system settings.';

  @override
  String get backgroundProtectionTaskUnavailable =>
      'This build can’t request continuous tasks. Keep the app open or use a remote host.';

  @override
  String get backgroundProtectionUnavailable =>
      'Protection unavailable—return to the app and retry, or use a remote host for long tasks.';

  @override
  String get backgroundProtectionCleanup => 'Wrapping up the previous protection session…';

  @override
  String get backgroundProtectionUpdateFailed => 'Couldn’t update background protection. Check status and retry.';

  @override
  String get remoteBackgroundProtectionTitle => 'Remote connection protection';

  @override
  String get remoteBackgroundAudioHint =>
      'Plays silent audio in the background (may use more battery). The system may still pause the connection.';

  @override
  String get remoteBackgroundLocationHint =>
      'Uses coarse background location only (never saved or sent). May use more battery.';

  @override
  String get remoteBackgroundLocationPermission => 'Grant background location access first.';

  @override
  String get botsFolderGone => 'This folder is gone';

  @override
  String get botsFolderReadFailed => 'Couldn’t read this folder';

  @override
  String get botsFolderOpenFailed => 'Couldn’t open this folder';

  @override
  String botsFolderCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count folders', one: '1 folder');
    return '$_temp0';
  }

  @override
  String get botsWorkingFolder => 'Working directory';

  @override
  String get botsFolderTeamDefault => 'Team workspace';

  @override
  String get botsFolderRoomDefault => 'Each Bot’s own directory';

  @override
  String get botsFolderHint => 'Folders on the connected host.';

  @override
  String get botsFolderCurrent => 'Current directory';

  @override
  String get botsFolderUnavailable => 'The connection or folder changed. Reopen to continue.';

  @override
  String get botsFolderNoChoices => 'No other folders on the host.';

  @override
  String get botsFolderConfirm => 'Use this working directory?';

  @override
  String get botsFolderRefused =>
      'The host refused this folder. It may be gone, inaccessible or protected. Choose another or retry.';

  @override
  String botsChildCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count child agents',
      one: '1 child agent',
    );
    return '$_temp0';
  }

  @override
  String get botsCurrentChat => 'Current chat';

  @override
  String botsSubagentCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count subagents', one: '1 subagent');
    return '$_temp0';
  }

  @override
  String botsRunningCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count running', one: '1 running');
    return '$_temp0';
  }

  @override
  String botsFailedCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count failed', one: '1 failed');
    return '$_temp0';
  }

  @override
  String botsNestedCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Includes $count child agents',
      one: 'Includes 1 child agent',
    );
    return '$_temp0';
  }

  @override
  String botsBackToParent(String title) {
    return 'Back to “$title”';
  }

  @override
  String botsTeamMemberCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Agent team, $count members',
      one: 'Agent team, 1 member',
    );
    return '$_temp0';
  }

  @override
  String get botsAgentTeam => 'Agent team';

  @override
  String botsSubagentRunningCount(int count, int running) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count subagents', one: '1 subagent');
    String _temp1 = intl.Intl.pluralLogic(running, locale: localeName, other: '$running running', one: '1 running');
    return '$_temp0, $_temp1';
  }

  @override
  String get botsSubagents => 'Subagents';

  @override
  String get botsNoSubagents => 'No subagents sent';

  @override
  String get botsOpenChatFirst => 'Open a chat first';

  @override
  String get botsTeamReadFailed => 'Couldn’t load the team';

  @override
  String get botsNoTeamOnHost => 'No agent team on this host';

  @override
  String get botsTeamNotEnabled => 'Agent team is off';

  @override
  String get botsTeamDescription => 'Agents work together on a shared task board';

  @override
  String get botsTeamEnabling => 'Turning on…';

  @override
  String get botsTeamEnable => 'Turn on team';

  @override
  String botsMembersWorking(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count members working',
      one: '1 member working',
    );
    return '$_temp0';
  }

  @override
  String get botsTeamStandby => 'All on standby';

  @override
  String get botsMembers => 'Members';

  @override
  String get botsTasks => 'Tasks';

  @override
  String get botsTeamRecordUnreadable => 'Couldn’t read a team record';

  @override
  String get botsMessages => 'Messages';

  @override
  String get botsOwner => 'Owner';

  @override
  String get botsTeamCreateHint => 'Ask AI to form a team in a chat';

  @override
  String get botsCurrent => 'Current';

  @override
  String get botsNoTasks => 'No tasks yet';

  @override
  String get botsTodo => 'To do';

  @override
  String get botsUnassigned => 'Unassigned';

  @override
  String botsTaskWaitingFor(String dependencies) {
    return 'Waiting for $dependencies';
  }

  @override
  String get botsWriteOverlap => 'Overlapping write scopes';

  @override
  String get botsWaitingDependencies => 'Waiting on dependencies';

  @override
  String get botsReadyToStart => 'Ready to start';

  @override
  String get botsTaskId => 'ID';

  @override
  String get botsDependencies => 'Dependencies';

  @override
  String get botsWriteScopes => 'Write scopes';

  @override
  String get botsMessagesReadFailed => 'Couldn’t load messages';

  @override
  String get botsNoMemberMessages => 'No messages between members yet';

  @override
  String get botsMessagesIncomplete => 'Some members’ messages didn’t load · Retry';

  @override
  String botsDateTime(String date, String time) {
    return '$date $time';
  }

  @override
  String get botsViewDetails => 'View details';

  @override
  String get botsAdmin => 'Admin';

  @override
  String get botsFullTextChanged => 'This conversation has changed';

  @override
  String get botsFullTextReopen => 'Open the message again';

  @override
  String get botsFullTextReadFailed => 'Couldn’t load the full text';

  @override
  String get botsShowAll => 'Show all';

  @override
  String get botsImagePlaceholder => '[Image]';

  @override
  String get botsSending => 'Sending';

  @override
  String get botsWriteOwn => 'Write your own';

  @override
  String get botsSubmit => 'Submit';

  @override
  String botsChooseModelFor(String name) {
    return 'Choose a model for $name';
  }

  @override
  String get botsModelGreeting => 'It’ll say hello once you choose';

  @override
  String get botsChooseModel => 'Choose model';

  @override
  String get botsSkipAnswer => 'Skip';

  @override
  String get botsBotGone => 'This bot is gone';

  @override
  String get botsWaitingModel => 'Choose a model';

  @override
  String get botsThinking => 'Thinking';

  @override
  String get botsMainBot => 'Main bot';

  @override
  String get botsIdle => 'Idle';

  @override
  String get botsAnsweredQuestion => 'You answered its question';

  @override
  String get botsEarlierMessages => 'Earlier messages';

  @override
  String botsComposerHint(String name) {
    return 'Message $name…';
  }

  @override
  String botsDeleteNamed(String name) {
    return 'Delete “$name”?';
  }

  @override
  String get botsDeleteBotBody => 'Its chats stay. Its memories move to the archive.';

  @override
  String get botsTokensToday => '24h tokens';

  @override
  String get botsMemoryUnit => 'Memories';

  @override
  String get botsRoomUnit => 'Group chats';

  @override
  String get botsProfile => 'Profile';

  @override
  String get botsModel => 'Model';

  @override
  String get botsBotName => 'Name';

  @override
  String get botsRole => 'Role';

  @override
  String get botsWriterExample => 'For example: Writer';

  @override
  String get botsInstructions => 'Instructions';

  @override
  String get botsInstructionsHint => 'How it should work';

  @override
  String get botsColor => 'Color';

  @override
  String get botsUsage => 'Usage';

  @override
  String get botsUsageScanning => 'Still counting older chats. Totals will fill in.';

  @override
  String get botsUsageRefresh => 'Refresh';

  @override
  String get botsToday => 'Last 24 hours';

  @override
  String get botsLastWeek => 'Last 7 days';

  @override
  String get botsLastMonth => 'Last 30 days';

  @override
  String botsMonthCalls(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Last 30 days · $count calls',
      one: 'Last 30 days · 1 call',
    );
    return '$_temp0';
  }

  @override
  String get botsFullRecord => 'Full record';

  @override
  String get botsEveryToolCall => 'Every tool call';

  @override
  String get botsUnsetMain => 'Unset main bot';

  @override
  String get botsSetMain => 'Set as main';

  @override
  String get botsDeleteBot => 'Delete bot';

  @override
  String get botsEffortOff => 'No thinking';

  @override
  String get botsEffortMinimal => 'Minimal';

  @override
  String get botsEffortLow => 'Low';

  @override
  String get botsEffortMedium => 'Medium';

  @override
  String get botsEffortHigh => 'High';

  @override
  String get botsEffortMax => 'Max';

  @override
  String botsNamedRecord(String name) {
    return '$name · Full record';
  }

  @override
  String get botsOrganizingNotes => 'Organizing notes';

  @override
  String get botsToolRun => 'run commands';

  @override
  String get botsToolRead => 'view files';

  @override
  String get botsToolEdit => 'edit files';

  @override
  String get botsToolSearch => 'search the web';

  @override
  String get botsToolBrowse => 'browse the web';

  @override
  String get botsToolMessage => 'contact other bots';

  @override
  String get botsToolGroup => 'chat with the group';

  @override
  String get botsToolMemory => 'organize memories';

  @override
  String get botsToolRecall => 'look through records';

  @override
  String get botsToolTeam => 'organize the team';

  @override
  String get botsToolAsk => 'ask you something';

  @override
  String get botsToolWork => 'work';

  @override
  String get botsJustNow => 'Just now';

  @override
  String botsCountHundredMillion(String value) {
    return '${value}M';
  }

  @override
  String botsCountTenThousand(String value) {
    return '${value}K';
  }

  @override
  String get botsModelNotSelected => 'Not selected';

  @override
  String botsYourPreview(String preview) {
    return 'You: $preview';
  }

  @override
  String botsEventWorking(String name) {
    return '$name started working';
  }

  @override
  String botsEventApproval(String name) {
    return '$name needs your approval';
  }

  @override
  String botsEventDone(String name) {
    return '$name finished working';
  }

  @override
  String botsEventStopped(String name) {
    return 'You stopped $name’s work';
  }

  @override
  String botsEventFailed(String name) {
    return '$name couldn’t answer';
  }

  @override
  String botsEventMissed(String name) {
    return '$name didn’t respond in time';
  }

  @override
  String botsEventLookup(String name) {
    return '$name looked through its chats';
  }

  @override
  String botsEventLookupQuery(String name, String query) {
    return '$name searched its chats for “$query”';
  }

  @override
  String botsEventResumed(String name) {
    return '$name resumed after restarting';
  }

  @override
  String botsEventCut(String name) {
    return '$name stopped after another restart interrupted it';
  }

  @override
  String get botsAutomation => 'Automation';

  @override
  String botsAutomationText(String text) {
    return 'Automation: $text';
  }

  @override
  String get botsOtherBot => 'Another bot';

  @override
  String botsMessageFrom(String name) {
    return 'Message from $name';
  }

  @override
  String botsEventReplied(String name) {
    return '$name replied';
  }

  @override
  String get botsGroupReplied => 'A reply in the group';

  @override
  String botsNamedGroupReplied(String name) {
    return 'A reply in “$name”';
  }

  @override
  String botsEventCalledStop(String name) {
    return '$name stopped the work';
  }

  @override
  String get botsChooseMember => 'Choose member';

  @override
  String get botsMentionMember => 'Mention member';

  @override
  String get botsRelayUnavailable => 'Bots aren’t available over Relay';

  @override
  String get botsUseSsh => 'Connect to this computer over SSH to use bots';

  @override
  String get botsTeamLoadFailed => 'Couldn’t load the bot team';

  @override
  String botsBotCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count bots', one: '1 bot');
    return '$_temp0';
  }

  @override
  String botsRoomCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count group chats', one: '1 group chat');
    return '$_temp0';
  }

  @override
  String get botsNewBot => 'New bot';

  @override
  String get botsGroupChat => 'Group chat';

  @override
  String get botsNewGroup => 'New group';

  @override
  String get botsDuplicateCreated => 'Copied. It will show up in the list shortly.';

  @override
  String get botsDuplicate => 'Duplicate Bot';

  @override
  String get botsDuplicateHint => 'Same settings, fresh chat and memory';

  @override
  String botsDuplicateNamed(String name) {
    return 'Duplicate $name?';
  }

  @override
  String get botsDuplicateBody =>
      'The new Bot keeps its job, instructions and model settings, starts with a fresh chat and personal memory, and gets its name from the host. When a model is available, it opens with a greeting.';

  @override
  String get botsChooseModelStart => 'Choose a model to start';

  @override
  String get botsNoChats => 'No chats yet';

  @override
  String botsUnreadCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count unread', one: '1 unread');
    return '$_temp0';
  }

  @override
  String get botsMainTag => 'Main';

  @override
  String get botsMemberNeedsApproval => 'A member needs approval';

  @override
  String botsNamedWorking(String name) {
    return '$name is working';
  }

  @override
  String botsNamesWorking(String names) {
    return '$names are working';
  }

  @override
  String botsMemberCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count members', one: '1 member');
    return '$_temp0';
  }

  @override
  String get botsUpdateRequired => 'DS Bot needs an update';

  @override
  String get botsInstall => 'Install DS Bot';

  @override
  String get botsUpdateForPhone => 'Update to use it on your phone';

  @override
  String get botsInstallDescription => 'Always-on bots, each with its own memory and role';

  @override
  String botsInstallOnHost(String host) {
    return 'Install on $host to get started';
  }

  @override
  String botsRunsOnHost(String host) {
    return 'Runs on $host';
  }

  @override
  String get botsInstalling => 'Installing';

  @override
  String get botsMemory => 'Memory';

  @override
  String get botsEditMemory => 'Edit memory';

  @override
  String get botsAddMemory => 'Add memory';

  @override
  String get botsMemoryReplyExample => 'For example: Keep replies short';

  @override
  String get botsMemoryDraftExample => 'For example: First draft by Friday';

  @override
  String botsMemoryCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Memory · $count', one: 'Memory · 1');
    return '$_temp0';
  }

  @override
  String get botsMemoryReadFailed => 'Couldn’t load memories';

  @override
  String get botsSummary => 'Summary';

  @override
  String get botsNoMemory => 'No memories yet';

  @override
  String get botsTeam => 'Team';

  @override
  String get botsSelf => 'Self';

  @override
  String get botsWrittenByYou => 'Written by you';

  @override
  String get botsNameRequired => 'Enter a name';

  @override
  String get botsRoleHint => 'What it does, in one sentence';

  @override
  String get botsNewInstructionsHint => 'How it should work and what to keep in mind';

  @override
  String get botsAppearance => 'Appearance';

  @override
  String get botsCreating => 'Creating';

  @override
  String get botsGroupNameOptional => 'Group name (optional)';

  @override
  String botsMembersSelected(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Members · $count selected',
      one: 'Members · 1 selected',
    );
    return '$_temp0';
  }

  @override
  String get botsPickTwoBots => 'Pick at least two bots';

  @override
  String get botsFullText => 'Full text';

  @override
  String botsTextPartial(String count) {
    return 'Showing the first $count characters';
  }

  @override
  String get botsTextCompletenessUnknown => 'Couldn’t confirm this is the complete text';

  @override
  String get botsRoomGone => 'This group chat is gone';

  @override
  String botsNamedSpeaking(String name) {
    return '$name is speaking';
  }

  @override
  String botsNamedActivity(String name, String activity) {
    return '$name: $activity';
  }

  @override
  String get botsWorking => 'Working';

  @override
  String get botsDiscussing => 'Discussing';

  @override
  String get botsTyping => 'Typing';

  @override
  String get botsGroupComposerHint => 'Message everyone…';

  @override
  String get botsDecline => 'Decline';

  @override
  String get botsAllowOnce => 'Allow once';

  @override
  String get botsPrivateChat => 'Chat privately';

  @override
  String get botsSetAdmin => 'Make admin';

  @override
  String get botsRemoveMember => 'Remove from group';

  @override
  String get botsDeleteRoomBody => 'The group’s records stay. Its memories move to the archive.';

  @override
  String botsNamedAdmin(String name) {
    return 'Admin $name';
  }

  @override
  String botsRoomWorkingCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count working', one: '1 working');
    return '$_temp0';
  }

  @override
  String botsMembersCountTitle(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Members · $count', one: 'Members · 1');
    return '$_temp0';
  }

  @override
  String get botsStopMember => 'Stop';

  @override
  String get botsAddMember => 'Add members';

  @override
  String get botsWhoAnswers => 'Who answers first';

  @override
  String get botsAdminFirst => 'Admin first';

  @override
  String get botsEveryoneInTurn => 'Take turns';

  @override
  String get botsGroupName => 'Group name';

  @override
  String get botsGroupNotice => 'Group notice';

  @override
  String get botsGroupNoticeHint => 'Every member sees this before speaking';

  @override
  String get botsDeleteGroup => 'Delete group';

  @override
  String get botsDiscardTitle => 'Discard changes?';

  @override
  String get botsKeepEditing => 'Keep editing';

  @override
  String get botsDiscard => 'Discard';

  @override
  String get botsProgress => 'Progress';

  @override
  String get botsGlyphRun => 'Run';

  @override
  String get botsGlyphJobOutput => 'List background jobs';

  @override
  String get botsGlyphJobs => 'Background jobs';

  @override
  String get botsGlyphStopJob => 'Stop background job';

  @override
  String get botsGlyphRead => 'Read';

  @override
  String get botsGlyphImage => 'View image';

  @override
  String get botsGlyphDeliver => 'Present files';

  @override
  String get botsGlyphWrite => 'Write';

  @override
  String get botsGlyphSearch => 'Search';

  @override
  String get botsGlyphFindFiles => 'Find files';

  @override
  String get botsGlyphOpenWeb => 'Open webpage';

  @override
  String get botsGlyphMessageAgent => 'Message subagent';

  @override
  String get botsGlyphInterruptAgent => 'Interrupt subagent';

  @override
  String get botsGlyphListModels => 'List subagent models';

  @override
  String get botsGlyphWorkflow => 'Workflow';

  @override
  String get botsGlyphLoop => 'Loop task';

  @override
  String get botsGlyphSkill => 'Use skill';

  @override
  String get botsGlyphTodo => 'Update to-dos';

  @override
  String get botsGlyphSetGoal => 'Set goal';

  @override
  String get botsGlyphViewGoal => 'View goal';

  @override
  String get botsGlyphUpdateGoal => 'Update goal';

  @override
  String get botsGlyphAsk => 'Ask question';

  @override
  String get botsCommunityEmpty => 'Nothing here yet';

  @override
  String get botsCommunityGroups => 'Chat groups';

  @override
  String get botsCommunity => 'Community';

  @override
  String get botsForum => 'Forum';

  @override
  String get botsForumSubtitle => 'Ask, share, connect';

  @override
  String get botsProjectHome => 'DSH Pocket project home';

  @override
  String get botsOpenSource => 'Open-source project';

  @override
  String get botsPluginCatalogFailed => 'Couldn’t open the plugin catalog';

  @override
  String get botsTapRetry => 'Tap to retry';

  @override
  String get botsFeaturedPlugins => 'Featured plugins';

  @override
  String botsPluginSource(String source) {
    return 'Plugin info from $source';
  }

  @override
  String get botsPromptIdeas => 'Try this';

  @override
  String get botsUpdates => 'What’s new';

  @override
  String get botsLink => 'link';

  @override
  String botsLinkOpenFailed(String host) {
    return 'Couldn’t open $host';
  }

  @override
  String botsYearMonth(int year, String month) {
    String _temp0 = intl.Intl.selectLogic(month, {
      '1': 'Jan',
      '2': 'Feb',
      '3': 'Mar',
      '4': 'Apr',
      '5': 'May',
      '6': 'Jun',
      '7': 'Jul',
      '8': 'Aug',
      '9': 'Sep',
      '10': 'Oct',
      '11': 'Nov',
      '12': 'Dec',
      'other': '$month',
    });
    return '$_temp0 $year';
  }

  @override
  String get botsCopyGroupNumber => 'Copy group number';

  @override
  String botsQrCodeLabel(String title) {
    return '$title QR code';
  }

  @override
  String get botsFiles => 'Files';

  @override
  String get botsEmptyCell => '(empty)';

  @override
  String botsYesterdayTime(String time) {
    return 'Yesterday $time';
  }

  @override
  String get botsOutsideWorkspace => 'Outside the workspace';

  @override
  String get botsNotFolder => 'This isn’t a folder';

  @override
  String get botsChatNotFound => 'Chat not found';

  @override
  String get botsBrowseUnsupported => 'This connection doesn’t support file browsing';

  @override
  String get botsWorkspace => 'Workspace';

  @override
  String get botsSearchFiles => 'Search files';

  @override
  String get botsGoUp => 'Go up';

  @override
  String get botsEmptyFolder => 'Empty folder';

  @override
  String botsFileCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count files', one: '1 file');
    return '$_temp0';
  }

  @override
  String botsTruncatedItems(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Only the first $count items are shown',
      one: 'Only the first item is shown',
    );
    return '$_temp0';
  }

  @override
  String get botsMoreActions => 'More actions';

  @override
  String get botsSearchFailed => 'Couldn’t search';

  @override
  String get botsNoResults => 'No results';

  @override
  String get botsCopyPath => 'Copy path';

  @override
  String get botsPetOutsideApp => 'Show outside the app';

  @override
  String get botsPetNotAuthorized => 'Not allowed';

  @override
  String get botsPetDisplayWhen => 'When to show';

  @override
  String get botsPetWhenActive => 'When active';

  @override
  String get botsPetAlways => 'Always';

  @override
  String get botsPetFadeIdle => 'Fade when idle';

  @override
  String get botsPetFadeIdleHint => 'With nothing going on, the pet and your companion fade back a little';

  @override
  String get botsPetOverlayShows => 'Show in the floating window';

  @override
  String get botsPetOverlayPixel => 'Pixel pet';

  @override
  String get botsPetOverlayCompanion => 'Room companion';

  @override
  String botsPetOverlayCompanionNamed(String name) {
    return '$name from the Room';
  }

  @override
  String get botsPetOverlayNoPack => 'Invite a character in the Companion Room first';

  @override
  String get botsPetOverlayPackBroken => 'The character pack is incomplete. Import it again in the Companion Room';

  @override
  String get botsPetOverlayUnavailable => 'This phone can\'t show your companion right now';

  @override
  String get botsPetOverlayCompanionHint =>
      'Tap to play with her, tap twice to open the chat. Uses more battery than the pixel pet. It stops when the screen is off or the window is hidden';

  @override
  String get botsPetOverlayLoading => 'Bringing your companion out…';

  @override
  String get botsPetOverlayFallback => 'Your companion couldn\'t come out. The pixel pet is filling in';

  @override
  String get botsPetOverlayFraming => 'Framing';

  @override
  String get botsPetOverlayFramingFull => 'Full body';

  @override
  String get botsPetOverlayFramingHalf => 'Half body';

  @override
  String get botsPetOverlayFramingHint => 'Changing the framing reloads the character';

  @override
  String get botsPetSwitchDisabled => 'Switch disabled';

  @override
  String get botsPetRestrictedSettings => 'Allow restricted settings';

  @override
  String get botsPetHiddenToday => 'Hidden for today';

  @override
  String get botsPetRestore => 'Restore';

  @override
  String get botsPetChange => 'Change pet';

  @override
  String get botsPetHideHour => 'Hide for 1 hour';

  @override
  String get botsPetSettings => 'Pet settings';

  @override
  String get botsPetDeepy => 'Deepy';

  @override
  String get botsPetWhaleGirl => 'Whale girl';

  @override
  String get botsPetPinkFish => 'Pink fish';

  @override
  String get botsPetNone => 'None';

  @override
  String get botsPets => 'Pets';

  @override
  String get botsPetSource => 'From DSH-TUI';

  @override
  String get botsPetImport => 'Import';

  @override
  String get botsPetImportHint =>
      'Bring your own pixel pet: a zip with pack.json and PNG frame sheets; the format is in docs/design/pets.md in the repository. Long-press an imported pet to delete it.';

  @override
  String get botsPetMake => 'Make a pet with AI';

  @override
  String get botsPetMakeSubtitle => 'Turn GIFs, stickers or a theme into a pet pack';

  @override
  String botsPetImportDone(String name) {
    return '$name is here';
  }

  @override
  String botsPetCodexTitle(String name) {
    return '$name was converted from a Codex pet';
  }

  @override
  String get botsPetCodexBody => 'Most of it carries over as it was. A few things differ:';

  @override
  String get botsPetCodexOk => 'Got it';

  @override
  String get botsPetCodexLoops =>
      'Motions loop until the state changes, instead of settling back to idle after a few rounds as in Codex';

  @override
  String get botsPetCodexRoamLeft => 'Walking left mirrors the walking-right row';

  @override
  String get botsPetCodexDrag => 'Dragging always uses the facing-right row';

  @override
  String get botsPetCodexSleep => 'Sleeping shows the first idle frame';

  @override
  String get botsPetCodexLook => 'The look-in-each-direction cells are not used';

  @override
  String get botsPetCodexWebp => 'The WebP sheet was converted to PNG';

  @override
  String get botsPetCodexCustomTracks => 'Custom motion rows are not tied to any state';

  @override
  String get botsPetCodexFps => 'Frame rates were rounded to whole milliseconds';

  @override
  String get botsPetCodexOneShot => 'Where a play-once motion returns to is decided by DSH';

  @override
  String get botsPetCodexMissingAuthor => 'The pack names no author';

  @override
  String get botsPetCodexMissingLicense => 'The pack names no license';

  @override
  String get botsPetCodexMissingSource => 'The pack names no source';

  @override
  String botsPetImportReplaced(String name) {
    return '$name was updated';
  }

  @override
  String get botsPetImportNotZip => 'That isn\'t a zip file';

  @override
  String get botsPetImportNoPack => 'There\'s no pack.json in the zip';

  @override
  String botsPetImportBadPack(String detail) {
    return 'pack.json has a problem: $detail';
  }

  @override
  String botsPetImportMissingSheet(String name) {
    return 'The zip is missing the sheet $name';
  }

  @override
  String botsPetImportBadSheet(String name) {
    return 'A sheet isn\'t right: $name (a complete PNG, at most 4096 pixels a side, every frame inside it)';
  }

  @override
  String get botsPetImportTooLarge => 'This pet pack is too big';

  @override
  String get botsPetImportStorage => 'Couldn\'t save it on the phone. Try again';

  @override
  String botsPetRemoveTitle(String name) {
    return 'Delete $name?';
  }

  @override
  String get botsPetRemoveBody => 'You can import it again later.';

  @override
  String botsPetRemoveFailed(String name) {
    return 'Couldn\'t delete $name. Try again';
  }

  @override
  String get botsPetSize => 'Size';

  @override
  String get botsPetCustomSize => 'Custom size';

  @override
  String get botsPetQuiet => 'Quiet mode';

  @override
  String get botsPetQuietSubtitle => 'Animations only, no bubbles';

  @override
  String get botsPetShowNow => 'Show now';

  @override
  String botsPetHiddenUntil(String time) {
    return 'Hidden until $time';
  }

  @override
  String get botsKeyEsc => 'Send Esc';

  @override
  String get botsKeyTab => 'Send Tab';

  @override
  String get botsKeyLeft => 'Left';

  @override
  String get botsKeyUp => 'Up';

  @override
  String get botsKeyDown => 'Down';

  @override
  String get botsKeyRight => 'Right';

  @override
  String get botsKeyPipe => 'Pipe';

  @override
  String get botsKeyTilde => 'Tilde';

  @override
  String get botsKeySlash => 'Slash';

  @override
  String get botsKeyDash => 'Hyphen';

  @override
  String get botsTerminal => 'Terminal';

  @override
  String get botsTerminalShowKeyboard => 'Show keyboard';

  @override
  String get botsTerminalRename => 'Rename terminal';

  @override
  String get botsTerminalName => 'Terminal name';

  @override
  String get botsTerminalRenameFailed => 'Couldn’t rename';

  @override
  String botsTerminalCloseNamed(String title) {
    return 'Close “$title”?';
  }

  @override
  String get botsTerminalCloseBody => 'Processes inside will end';

  @override
  String get botsTerminalUnsupported => 'Terminal isn’t available on this connection';

  @override
  String get botsTerminalSupportedHosts => 'Available on this phone, an SSH host or a Remote computer';

  @override
  String get botsTerminalOpening => 'Opening terminal…';

  @override
  String get botsTerminalNone => 'No open terminals';

  @override
  String get botsTerminalNew => 'New terminal';

  @override
  String get botsTerminalClose => 'Close terminal';

  @override
  String get botsTerminalChooseShell => 'Choose shell';

  @override
  String get botsTerminalShellFailed => 'Couldn’t load shells';

  @override
  String get botsTerminalReading => 'Reading…';

  @override
  String get botsTerminalDefaultShell => 'Default shell';

  @override
  String get botsTerminalOtherDevice => 'Another device is typing';

  @override
  String get botsTerminalTakeOver => 'Take over';

  @override
  String get botsTerminalStarting => 'Starting…';

  @override
  String get botsTerminalConnecting => 'Connecting…';

  @override
  String get botsTerminalDisconnected => 'Disconnected';

  @override
  String get botsTerminalReconnect => 'Reconnect';

  @override
  String get botsTerminalEnded => 'Ended';

  @override
  String botsTerminalExitCode(int code) {
    return 'Ended · Exit code $code';
  }

  @override
  String get botsTerminalGone => 'This terminal is gone';

  @override
  String get botsTerminalLimit => 'Close unused terminals first';

  @override
  String get botsToolWorkingRun => 'Running commands';

  @override
  String botsToolApprovalRun(String name) {
    return '$name wants to run commands';
  }

  @override
  String get botsToolWorkingRead => 'Viewing files';

  @override
  String botsToolApprovalRead(String name) {
    return '$name wants to view files';
  }

  @override
  String get botsToolWorkingEdit => 'Editing files';

  @override
  String botsToolApprovalEdit(String name) {
    return '$name wants to edit files';
  }

  @override
  String get botsToolWorkingSearch => 'Searching the web';

  @override
  String botsToolApprovalSearch(String name) {
    return '$name wants to search the web';
  }

  @override
  String get botsToolWorkingBrowse => 'Browsing the web';

  @override
  String botsToolApprovalBrowse(String name) {
    return '$name wants to browse the web';
  }

  @override
  String get botsToolWorkingMessage => 'Contacting other bots';

  @override
  String botsToolApprovalMessage(String name) {
    return '$name wants to contact other bots';
  }

  @override
  String get botsToolWorkingGroup => 'Chatting with the group';

  @override
  String botsToolApprovalGroup(String name) {
    return '$name wants to chat with the group';
  }

  @override
  String get botsToolWorkingMemory => 'Organizing memories';

  @override
  String botsToolApprovalMemory(String name) {
    return '$name wants to organize memories';
  }

  @override
  String get botsToolWorkingRecall => 'Looking through records';

  @override
  String botsToolApprovalRecall(String name) {
    return '$name wants to look through records';
  }

  @override
  String get botsToolWorkingTeam => 'Organizing the team';

  @override
  String botsToolApprovalTeam(String name) {
    return '$name wants to organize the team';
  }

  @override
  String get botsToolWorkingAsk => 'Preparing to ask you';

  @override
  String botsToolApprovalAsk(String name) {
    return '$name wants to ask you something';
  }

  @override
  String get botsToolWorkingWork => 'Working';

  @override
  String botsToolApprovalWork(String name) {
    return '$name wants to work';
  }

  @override
  String get botsEveryone => 'Everyone';

  @override
  String get botsActivelyRunning => 'Running';

  @override
  String get botsListSeparator => ', ';

  @override
  String get botsNameSeparator => ', ';

  @override
  String get botsGlyphSubagent => 'Subagent';

  @override
  String get botsGlyphWebSearch => 'Web search';

  @override
  String botsSenderPreview(String name, String preview) {
    return '$name: $preview';
  }

  @override
  String botsAgentSemantics(String title, String state) {
    return '$title, $state';
  }

  @override
  String botsViewMetric(Object label, Object value) {
    return '$label: $value';
  }

  @override
  String get botsEffortXhigh => 'Extra high';

  @override
  String get botsRelayLimit => 'Bot relay limit';

  @override
  String get botsRelayLimitHint =>
      'Pause after this many Bot-to-Bot calls since your last message. Enter a whole number from 1 to 200, or leave empty for the default.';

  @override
  String botsRelayLimitDefault(int count) {
    return 'Default: $count';
  }

  @override
  String get botsRelayLimitInvalid => 'Enter a whole number from 1 to 200.';

  @override
  String get botsRelayLimitRestore => 'Restore default';

  @override
  String get botsRelayLimitConnectionChanged => 'The connection changed. Close this sheet and open it again.';

  @override
  String get botsMobileUnsupportedTitle => 'DS Bot isn\'t on mobile yet';

  @override
  String get botsMobileApiRequired => 'Use it in DSH Web for now';

  @override
  String get botsMobileApiMissing => 'Not on mobile yet. Use it in DSH Web for now';

  @override
  String get botsCreationConnectionChanged => 'The connection changed. Reopen this form to create on the current host.';

  @override
  String get botsTeamModeOff => 'Team mode is off for this conversation';

  @override
  String get botsTeamModeHint =>
      'With it on, the lead agent can bring in teammates to split the work, all sharing one task board.';

  @override
  String get botsTeamModeKept => 'Earlier teammates and tasks are still here.';

  @override
  String get botsTeamModeOn => 'Turn on team mode';

  @override
  String get botsTeamModeTurnOff => 'Turn off team mode';

  @override
  String get botsTeamModeOffDone => 'Team mode is off. Teammates and tasks are kept';

  @override
  String get botsTeamModeFailed => 'That didn’t switch. Try again';

  @override
  String get botsTeamModeUnsupported => 'This connection can\'t switch team mode yet';

  @override
  String get brandXiaomi => 'Xiaomi / Redmi';

  @override
  String get brandHuawei => 'Huawei';

  @override
  String get brandHonor => 'Honor';

  @override
  String get brandOppo => 'OPPO / OnePlus / realme';

  @override
  String get brandSamsung => 'Samsung';

  @override
  String get brandVivoOs => 'vivo / iQOO (OriginOS)';

  @override
  String get brandXiaomiOs => 'Xiaomi / Redmi (HyperOS, MIUI)';

  @override
  String get brandHuaweiOs => 'Huawei / Honor (HarmonyOS, MagicOS)';

  @override
  String get brandOppoOs => 'OPPO / OnePlus / realme (ColorOS)';

  @override
  String get brandSamsungOs => 'Samsung (One UI)';

  @override
  String get brandZhihu => 'Zhihu';

  @override
  String get catalogCurrentChat => 'Current chat';

  @override
  String get catalogChatDetails => 'Chat details';

  @override
  String get catalogChatDetailsSummary => 'Trajectory, changes and progress';

  @override
  String get catalogArtifacts => 'Output files';

  @override
  String get catalogArtifactsSummary => 'Preview, share and save';

  @override
  String get catalogFiles => 'Files';

  @override
  String get catalogFilesSummary => 'Browse and preview';

  @override
  String get catalogTerminal => 'Terminal';

  @override
  String get catalogTerminalSummary => 'Workspace terminal';

  @override
  String get catalogExport => 'Export chat log';

  @override
  String get catalogExportSummary => 'Save as ZIP';

  @override
  String get catalogJobs => 'Background jobs';

  @override
  String get catalogJobsSummary => 'View output or stop jobs';

  @override
  String get catalogPlanGoal => 'Plan and goal';

  @override
  String get catalogPlanGoalSummary => 'Goals, plans and to-dos';

  @override
  String get catalogSkills => 'Skills';

  @override
  String get catalogSkillsSummary => 'Use skills in chats';

  @override
  String get catalogSubagents => 'Subagents';

  @override
  String get catalogSubagentsSummary => 'Lineage and status; tap to chat';

  @override
  String get catalogReference => 'Reference files and chats';

  @override
  String get catalogReferenceSummary => 'Use @ in the composer';

  @override
  String get catalogAutomationSection => 'Automation';

  @override
  String get catalogSchedules => 'Automations';

  @override
  String get catalogSchedulesSummary => 'Scheduled and recurring tasks';

  @override
  String get catalogAgentModelsSection => 'Agents and models';

  @override
  String get catalogPermission => 'Permissions';

  @override
  String get catalogPermissionSummary => 'Choose when to ask for approval';

  @override
  String get catalogAgentPresets => 'Agent presets';

  @override
  String get catalogAgentPresetsSummary => 'How new chats work';

  @override
  String get catalogModels => 'Models';

  @override
  String get catalogModelsSummary => 'Subscriptions and custom providers';

  @override
  String get catalogSubagentSettings => 'Subagent settings';

  @override
  String get catalogSubagentSettingsSummary => 'Depth, parallelism and models';

  @override
  String get catalogAgentLoop => 'Agent loop';

  @override
  String get catalogAgentLoopSummary => 'Parallel tool call limit';

  @override
  String get catalogShellSettings => 'Command execution';

  @override
  String get catalogShellSettingsSummary => 'Timeouts and output limits';

  @override
  String get catalogWebSearch => 'Web search';

  @override
  String get catalogWebSearchSummary => 'Search service and budget';

  @override
  String get catalogPlugins => 'Plugins';

  @override
  String get catalogPluginsSummary => 'Installed plugins and markets';

  @override
  String get catalogPluginInventory => 'Plugin inventory';

  @override
  String get catalogPluginInventorySummary => 'All loaded plugins';

  @override
  String get catalogCordisSummary => 'Dynamic panels from plugins';

  @override
  String get catalogAgentTeam => 'Agent team';

  @override
  String get catalogAgentTeamSummary => 'Members, task board and messages';

  @override
  String get catalogCotTranslation => 'Translate thinking';

  @override
  String get catalogCotTranslationSummary => 'Expand thinking, then tap “Translate”';

  @override
  String get catalogVoiceInput => 'Voice input';

  @override
  String get catalogVoiceInputSummary => 'Microphone in the composer';

  @override
  String get catalogCommunitySharingSection => 'Community and sharing';

  @override
  String get catalogForum => 'Forum';

  @override
  String get catalogForumSummary => 'Ask, share and meet others';

  @override
  String get catalogCommunity => 'Community';

  @override
  String get catalogCommunitySummary => 'Highlights and group chats';

  @override
  String get catalogBotSummary => 'Bot teams and group chats';

  @override
  String get catalogShareProfile => 'Share configuration';

  @override
  String get catalogShareProfileSummary => 'Plugins, settings and skills';

  @override
  String get catalogHostsSettingsSection => 'Hosts and settings';

  @override
  String get catalogSearch => 'Search chats';

  @override
  String get catalogSearchSummary => 'Find by title or content';

  @override
  String get catalogNotifications => 'Notifications';

  @override
  String get catalogNotificationsSummary => 'Completion and approval alerts';

  @override
  String get catalogWorkspaces => 'Workspaces';

  @override
  String get catalogWorkspacesSummary => 'Add and switch folders';

  @override
  String get catalogGeneral => 'General';

  @override
  String get catalogGeneralSummary => 'Display, sending and log uploads';

  @override
  String get catalogAccount => 'Account';

  @override
  String get catalogAccountSummary => 'Sign in, balance and top-ups';

  @override
  String get catalogRemoteSummary => 'Connect to a computer or server';

  @override
  String get catalogPhoneControl => 'Phone control';

  @override
  String get catalogPhoneControlSummary => 'See your screen and tap for you';

  @override
  String get catalogEngine => 'Local engine';

  @override
  String get catalogEngineSummary => 'Engine status and logs on this phone';

  @override
  String get catalogDiagnostics => 'Diagnostics';

  @override
  String get catalogDiagnosticsSummary => 'Export diagnostics bundle';

  @override
  String get catalogWebSummary => 'Official DSH interface';

  @override
  String get catalogPluginPanel => 'Plugin panel';

  @override
  String get catalogHostPluginMissing => 'This host doesn’t have this plugin';

  @override
  String get catalogAllFeatures => 'All features';

  @override
  String get catalogAllFeaturesSubtitle => 'DSH Web features, all here';

  @override
  String get catalogOpenChatFirst => 'Open a chat first';

  @override
  String get catalogNoOpenChat => 'No chat open';

  @override
  String get catalogOpenChat => 'Currently open chat';

  @override
  String get catalogOpenOrCreateChat => 'Open or start a chat first';

  @override
  String get catalogCordisHostClient => 'Backend and interface';

  @override
  String get catalogCordisHostOnly => 'Backend only';

  @override
  String get catalogCordisClientOnly => 'Interface only';

  @override
  String get catalogCordisPluginGone => 'This plugin is gone';

  @override
  String get catalogCordisStopFailed => 'Couldn’t stop';

  @override
  String get catalogCordisRemoveOne => 'This will stop and delete it.';

  @override
  String get catalogCordisRemove => 'Remove';

  @override
  String get catalogCordisRemoved => 'Removed';

  @override
  String get catalogCordisRemoveFailed => 'Couldn’t remove';

  @override
  String get catalogCordisChat => 'Chat';

  @override
  String get catalogCordisMakeup => 'Components';

  @override
  String get catalogCordisStopping => 'Stopping…';

  @override
  String get catalogCordisRemoving => 'Removing…';

  @override
  String get catalogSeatGone => 'Plugin no longer available';

  @override
  String catalogCordisRemoveTitle(String name) {
    return 'Remove “$name”?';
  }

  @override
  String catalogCordisRemoveVersions(int versions) {
    String _temp0 = intl.Intl.pluralLogic(
      versions,
      locale: localeName,
      other: 'This will stop it and delete all $versions versions.',
      one: 'This will stop it and delete 1 version.',
    );
    return '$_temp0';
  }

  @override
  String catalogCordisVersionCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count versions', one: '1 version');
    return '$_temp0';
  }

  @override
  String get catalogToolsSection => 'Tools';

  @override
  String get catalogAllSettings => 'All settings';

  @override
  String get diagnosticsForAi => 'Let the AI read diagnostics';

  @override
  String get diagnosticsForAiHint => 'Write the snapshot where the engine can read it';

  @override
  String get diagnosticsForAiDone => 'Written — ask the AI to \"check the diagnostics\"';

  @override
  String get diagnosticsForAiFailed => 'Not written: the local runtime is not installed';

  @override
  String get chatBackgroundTaskNotice => 'Background task notice';

  @override
  String get chatBackgroundTaskMessage => 'Background task message';

  @override
  String chatHeaderJobs(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count background jobs',
      one: '1 background job',
    );
    return '$_temp0';
  }

  @override
  String get chatDeclineQuestion => 'Skip';

  @override
  String get chatChats => 'Chats';

  @override
  String get chatViewChatDetails => 'View chat details';

  @override
  String get chatUnsent => 'In queue · Waiting for a turn';

  @override
  String get chatFailedSubmission => 'Failed · Input kept';

  @override
  String get chatEditFailedSubmission => 'Edit and resend';

  @override
  String get chatErrReasoningEffortUnsupported =>
      'This model does not support the selected reasoning effort. Change the effort or model.';

  @override
  String get chatSteerNextStep => 'Steer · Next step';

  @override
  String get chatQueuedAfterTurn => 'Queued · Next turn';

  @override
  String get chatSteering => 'Steering';

  @override
  String get chatQueued => 'Queued';

  @override
  String get chatStoppingTurn => 'Stopping this turn';

  @override
  String get chatSending => 'Sending';

  @override
  String get chatSendNow => 'Send now';

  @override
  String get chatSwitchToSteer => 'Steer instead';

  @override
  String get chatWithdraw => 'Undo';

  @override
  String get chatContinuedInNewChat => 'Continued in a new chat';

  @override
  String get chatReadOriginalImageFailed => 'Couldn’t read the original image. Try again.';

  @override
  String get chatRegenerateFailed => 'Couldn’t regenerate';

  @override
  String get chatRegeneratedInNewChat => 'Regenerating reply';

  @override
  String get chatRegenerateQueueUnknown =>
      'Couldn’t check the new chat for carried-over queued messages, so your prompt is back in the box to send when ready';

  @override
  String get chatOpenedInNewChatReattach => 'Sending saves a new version. Add attachments again.';

  @override
  String get chatOpenedInNewChat => 'Editing. Send to save a new version.';

  @override
  String chatForkQueuedLeft(String message, int left) {
    String _temp0 = intl.Intl.pluralLogic(
      left,
      locale: localeName,
      other: '$message ($left queued messages stayed behind)',
      one: '$message (1 queued message stayed behind)',
    );
    return '$_temp0';
  }

  @override
  String get chatReturnToOriginal => 'Back to original chat';

  @override
  String chatWaitingCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count items need approval',
      one: '1 item needs approval',
    );
    return '$_temp0';
  }

  @override
  String chatWaitingBackToBottom(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count items need approval, back to bottom',
      one: '1 item needs approval, back to bottom',
    );
    return '$_temp0';
  }

  @override
  String get chatBackToBottom => 'Back to bottom';

  @override
  String get chatCreateFailed => 'Couldn’t create chat';

  @override
  String chatPresetFallback(String missing, String used) {
    return 'Preset “$missing” isn’t loaded, so this chat starts in “$used”';
  }

  @override
  String chatPresetFallbackNoDefault(String used) {
    return 'No default preset is set, so this chat starts in “$used”';
  }

  @override
  String get chatSendMode => 'Send mode';

  @override
  String get chatSteer => 'Steer';

  @override
  String get chatSteerHint => 'The AI sees it next step, without interrupting';

  @override
  String get chatInterruptAndSend => 'Interrupt and send';

  @override
  String get chatInterruptHint => 'Stop the current task and handle this first';

  @override
  String get chatQueue => 'Queue';

  @override
  String get chatQueueHint => 'Send after this turn';

  @override
  String get chatDictateMore => 'Keep talking';

  @override
  String get chatDictateMoreHint => 'Your words go into the draft';

  @override
  String chatKeyContextSemantics(String percent) {
    return 'Context $percent used';
  }

  @override
  String get chatWithdrawnEditable => 'Undone. Edit and send again.';

  @override
  String get chatWithdrawn => 'Undone';

  @override
  String chatAttachmentLimit(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Up to $count attachments per message',
      one: 'Up to 1 attachment per message',
    );
    return '$_temp0';
  }

  @override
  String get chatAttachmentPermission => 'Permission needed — enable it in system settings.';

  @override
  String get chatOpenAttachmentFailed => 'Couldn’t open attachment';

  @override
  String get chatReadFailed => 'Couldn’t read';

  @override
  String get chatReadImageFailed => 'Couldn’t read image';

  @override
  String get chatOpenChatFirst => 'Open a chat first';

  @override
  String get chatTurnCompleted => 'This turn is complete';

  @override
  String get chatTurnError => 'Something went wrong this turn';

  @override
  String get chatAnswerHint => 'Type your answer…';

  @override
  String get chatAnswerMode => 'Send text as an answer';

  @override
  String get chatMessageMode => 'Send a new message';

  @override
  String get chatQuestionAnswered => 'Answered';

  @override
  String get chatStarting => 'Starting';

  @override
  String get chatConnecting => 'Connecting';

  @override
  String get chatDisconnected => 'Disconnected';

  @override
  String get chatReconnecting => 'Reconnecting';

  @override
  String get chatGenerating => 'Generating';

  @override
  String get chatGoToSettings => 'Open settings';

  @override
  String get chatListeningEllipsis => 'Listening…';

  @override
  String get chatTranscribingEllipsis => 'Transcribing…';

  @override
  String get chatConnectToSend => 'Connect to the engine to send';

  @override
  String get chatGeneratingSteerHint => 'Generating · Type to steer';

  @override
  String get chatComposerHint => 'Message DSH…';

  @override
  String get chatStopGenerating => 'Stop generating';

  @override
  String get chatVoiceInput => 'Voice input';

  @override
  String get chatStopVoiceInput => 'Stop voice input';

  @override
  String get chatGoal => 'Goal';

  @override
  String get chatGoalActions => 'Goal actions';

  @override
  String get chatGoalBlocked => 'Blocked';

  @override
  String chatGoalRoundLimit(int rounds, int max) {
    return 'Round $rounds / $max';
  }

  @override
  String chatGoalRound(int rounds) {
    return 'Round $rounds';
  }

  @override
  String get chatEditGoal => 'Edit goal';

  @override
  String get chatPauseGoal => 'Pause';

  @override
  String get chatPauseGoalHint => 'Pause automatic progress';

  @override
  String get chatResumeGoal => 'Resume';

  @override
  String get chatResumeGoalHint => 'Resume automatic progress';

  @override
  String get chatClearGoal => 'Clear goal';

  @override
  String get chatGoalHint => 'What do you want to get done?';

  @override
  String get chatClearGoalTitle => 'Clear goal?';

  @override
  String chatTodoCurrent(String content) {
    return 'Working on: $content';
  }

  @override
  String chatTodoNext(String content) {
    return 'Next: $content';
  }

  @override
  String get chatTodoAllDone => 'All done';

  @override
  String chatTodoSemantics(String count, String label) {
    return 'To-do $count, $label';
  }

  @override
  String get chatCollapseTodos => 'Collapse list';

  @override
  String get chatExpandTodos => 'Expand list';

  @override
  String chatDockFolded(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count status bars stacked',
      one: '1 status bar stacked',
    );
    return '$_temp0';
  }

  @override
  String get chatDockSpread => 'Expand';

  @override
  String get chatDockFold => 'Fold the status bars';

  @override
  String get chatDockNext => 'Next card';

  @override
  String get chatDockPrevious => 'Previous card';

  @override
  String get chatTodoNotStarted => 'Not started';

  @override
  String get chatFile => 'File';

  @override
  String get chatFolder => 'Folder';

  @override
  String get chatChat => 'Chat';

  @override
  String get chatSubagent => 'Subagent';

  @override
  String get chatRecent => 'Recent';

  @override
  String get chatMentionSearching => 'Searching…';

  @override
  String get chatMentionNoFiles => 'No matching files';

  @override
  String get chatMentionNoMatches => 'No matching files or chats';

  @override
  String get chatQuote => 'Quote';

  @override
  String get chatOpenFolder => 'Open folder';

  @override
  String get chatJustNow => 'Just now';

  @override
  String chatMentionAgeMinutes(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count min', one: '1 min');
    return '$_temp0';
  }

  @override
  String chatMentionAgeHours(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count h', one: '1 h');
    return '$_temp0';
  }

  @override
  String chatMentionAgeDays(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count days', one: '1 day');
    return '$_temp0';
  }

  @override
  String chatMentionAgeMonths(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count months', one: '1 month');
    return '$_temp0';
  }

  @override
  String chatMentionAgeYears(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count years', one: '1 year');
    return '$_temp0';
  }

  @override
  String get chatMermaidChart => 'Mermaid chart';

  @override
  String get chatPreview => 'Preview';

  @override
  String get chatUnwrapLines => 'Unwrap lines';

  @override
  String get chatWrapLines => 'Wrap lines';

  @override
  String get chatAlertNote => 'Note';

  @override
  String get chatAlertTip => 'Tip';

  @override
  String get chatAlertImportant => 'Important';

  @override
  String get chatAlertWarning => 'Warning';

  @override
  String get chatAlertCaution => 'Caution';

  @override
  String get chatImage => 'Image';

  @override
  String get chatImageNotFound => 'Image not found';

  @override
  String get chatImageOffline => 'Not connected to DSH';

  @override
  String get chatImageTooLarge => 'Image too large';

  @override
  String get chatImageReadFailed => 'Can’t read file';

  @override
  String get chatImageDisplayFailed => 'Can’t display';

  @override
  String get chatImageTapToView => 'Tap to view';

  @override
  String get chatImageTapToRetry => 'Tap to retry';

  @override
  String get chatImageUnsupportedAddress => 'Unsupported address';

  @override
  String get chatMermaidNeedsNetwork => 'Needs internet';

  @override
  String get chatMermaidSyntaxError => 'Invalid chart syntax';

  @override
  String get chatChartPreview => 'Chart preview';

  @override
  String get chatCopyCode => 'Copy code';

  @override
  String get chatChartClosed => 'Chart closed';

  @override
  String get chatVoiceMicrophoneFailed => 'Couldn’t open microphone';

  @override
  String get chatVoicePermissionOff => 'Microphone access is off';

  @override
  String get chatVoicePermissionNeeded => 'Voice input needs microphone access';

  @override
  String get chatVoiceUnavailable => 'Speech recognition isn’t available on this phone';

  @override
  String get chatVoiceNotHeard => 'Didn’t catch that. Try again.';

  @override
  String get chatVoiceTranscriptionFailed => 'Couldn’t transcribe this recording';

  @override
  String get chatVoiceNetworkFailed => 'Couldn’t transcribe. Check your connection.';

  @override
  String get chatVoiceLanguageUnsupported => 'This language isn’t supported yet';

  @override
  String get chatVoiceMicrophoneBusy => 'Microphone is in use';

  @override
  String get chatVoiceBusy => 'Speech recognition is busy. Try again later.';

  @override
  String get chatVoiceRecognitionFailed => 'Speech recognition failed';

  @override
  String get chatListening => 'Listening';

  @override
  String get chatTranscribing => 'Transcribing';

  @override
  String get chatCancelVoiceInput => 'Cancel voice input';

  @override
  String get chatViewTurnTrace => 'View turn trajectory';

  @override
  String chatTokensPerSecond(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'About $count tokens/s',
      one: 'About 1 token/s',
    );
    return '$_temp0';
  }

  @override
  String get chatNoTokensStreaming => 'No text streaming';

  @override
  String chatCurrentStep(String step) {
    return 'This step $step';
  }

  @override
  String chatTodoProgress(int done, int total) {
    return 'To-do progress $done/$total';
  }

  @override
  String chatProgress(int done, int total) {
    return 'Progress $done/$total';
  }

  @override
  String get chatApproveCommand => 'Allow this command?';

  @override
  String get chatApproveWrite => 'Allow writing this file?';

  @override
  String get chatApproveEdit => 'Allow editing this file?';

  @override
  String get chatApproveWebpage => 'Allow opening this page?';

  @override
  String get chatApproveSearch => 'Allow web search?';

  @override
  String chatApproveTool(String name) {
    return 'Allow “$name”?';
  }

  @override
  String get chatDecline => 'Decline';

  @override
  String get chatAllowOnce => 'Allow once';

  @override
  String get chatAllowSimilar => 'Allow similar';

  @override
  String chatAllowSimilarRule(String rule) {
    return 'Allow similar · $rule';
  }

  @override
  String get chatAllowSessionBypass => 'Allow all in this chat';

  @override
  String get chatAllowForChat => 'Allow for chat';

  @override
  String get chatSaveToDownloads => 'Save to Downloads';

  @override
  String get chatCopyPath => 'Copy path';

  @override
  String get chatOpenInDefaultApp => 'Open in default app';

  @override
  String get chatDownloadsFolderHint => 'Downloads/DSH-Go folder';

  @override
  String chatSavedToDownloadsPath(String path) {
    return 'Saved to Downloads/$path';
  }

  @override
  String chatSavedToPath(String path) {
    return 'Saved to $path';
  }

  @override
  String chatDeliveredFiles(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Delivered $count files',
      one: 'Delivered 1 file',
    );
    return '$_temp0';
  }

  @override
  String chatGeneratedFiles(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Generated $count files',
      one: 'Generated 1 file',
    );
    return '$_temp0';
  }

  @override
  String chatAllFiles(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'All $count files', one: '1 file in total');
    return '$_temp0';
  }

  @override
  String get chatCollapseFileList => 'Collapse file list';

  @override
  String chatExpandAllFiles(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Expand all $count files',
      one: 'Expand 1 file',
    );
    return '$_temp0';
  }

  @override
  String get chatDownloading => 'Downloading…';

  @override
  String chatDownloadingPercent(int percent) {
    return 'Downloading… $percent%';
  }

  @override
  String get chatOpening => 'Opening…';

  @override
  String get chatSavingToDownloads => 'Saving to Downloads…';

  @override
  String get chatOpenInPhoneApp => 'Open in an app on this phone';

  @override
  String get chatMoreActions => 'More actions';

  @override
  String get chatAlreadyInDownloads => 'Already in Downloads on this phone';

  @override
  String get chatArtifactCopyPathOnly => 'This connection can’t read files. You can copy the path.';

  @override
  String get chatReplying => 'Replying';

  @override
  String get chatInterrupted => 'Interrupted';

  @override
  String get chatGallery => 'Photos';

  @override
  String get chatTakePhoto => 'Take photo';

  @override
  String get chatAddAttachment => 'Add image or file';

  @override
  String chatRemoveAttachment(String name) {
    return 'Remove “$name”';
  }

  @override
  String get chatAutoApproveCommands => 'Allow commands automatically';

  @override
  String get chatAutoApproving => 'Auto-approving';

  @override
  String chatViewMoreChanges(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'View changes, $count more files',
      one: 'View changes, 1 more file',
    );
    return '$_temp0';
  }

  @override
  String get chatViewChanges => 'View changes';

  @override
  String chatChangedFiles(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Changed $count files',
      one: 'Changed 1 file',
    );
    return '$_temp0';
  }

  @override
  String chatMoreFiles(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count more files', one: '1 more file');
    return '$_temp0';
  }

  @override
  String chatFileChangeSemantics(String path, int added, int removed) {
    String _temp0 = intl.Intl.pluralLogic(added, locale: localeName, other: '$added lines added', one: '1 line added');
    String _temp1 = intl.Intl.pluralLogic(
      removed,
      locale: localeName,
      other: '$removed lines deleted',
      one: '1 line deleted',
    );
    return '$path, $_temp0, $_temp1';
  }

  @override
  String get chatNewFileSuffix => '  New';

  @override
  String get chatPathCopied => 'Path copied';

  @override
  String chatCommandCompacted(int count, String tokens) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Compacted $count history items (~$tokens tokens)',
      one: 'Compacted 1 history item (~$tokens tokens)',
    );
    return '$_temp0';
  }

  @override
  String chatCommandPermissionChanged(String name) {
    return 'Switched to $name';
  }

  @override
  String chatCommandCurrentPermission(String name) {
    return 'Current permissions: $name';
  }

  @override
  String get chatCommandUnknownPermission => 'No such permission preset';

  @override
  String get chatCommandFeedbackRequired => 'Add feedback before sending';

  @override
  String get chatCommandFeedbackSubmitted => 'Feedback submitted';

  @override
  String get chatCommandNothingToCompact => 'Nothing to compact yet';

  @override
  String get chatCommandCompactionCancelled => 'Compaction cancelled';

  @override
  String get chatCommandCompactionRunning => 'Compacting context…';

  @override
  String get chatCommandCompactionCancelling => 'Cancelling compaction. Waiting for the host…';

  @override
  String get chatCommandCompactionUnconfirmed => 'Can’t confirm compaction status right now.';

  @override
  String get chatCommandCompactionPrevious => 'Last result unconfirmed. Check the chat first.';

  @override
  String get chatCommandCompactionCheck => 'Check status';

  @override
  String get chatCommandCompactionResume => 'Resume';

  @override
  String get chatCommandCompactionStorage => 'Couldn’t save the compaction request. Nothing was submitted.';

  @override
  String get chatCommandCompactionBusy => 'Busy. Try compacting later.';

  @override
  String get chatCommandCompactedSaveFailed => 'Compacted, but couldn’t save';

  @override
  String get chatCommandCompactUsage => '/compact takes no arguments';

  @override
  String get chatCommandHistoryChanged => 'The chat changed. Try again.';

  @override
  String get chatCommandCompactionFailed => 'Couldn’t compact. Try again.';

  @override
  String get chatCommandCompactionIncomplete => 'Compaction incomplete. Check the chat.';

  @override
  String get chatCommandPlanEnabled => 'Plan mode on';

  @override
  String get chatCommandPlanEnabling => 'Plan mode starts next step';

  @override
  String get chatCommandPlanDisabled => 'Plan mode off';

  @override
  String get chatCommandPlanDisabling => 'Plan mode ends next step';

  @override
  String get chatCommandPlanCancelled => 'Plan mode entry cancelled';

  @override
  String get chatCommandPlanInactive => 'Plan mode is off';

  @override
  String get chatCommandPlanNoAttachments => 'Can’t attach files when leaving plan mode';

  @override
  String get chatCommandNoGoal => 'No goal yet';

  @override
  String get chatCommandGoalRequired => 'Add a new goal before sending';

  @override
  String get chatCommandGoalAttachments => 'Send attachments with a goal';

  @override
  String get chatCommandGoalCleared => 'Goal cleared';

  @override
  String get chatCommandGoalInvalid => 'Can’t do that now. Check the goal.';

  @override
  String get chatCommandGoalExists => 'A goal exists. Edit or clear it first.';

  @override
  String get chatCommandGoalCreated => 'Goal set';

  @override
  String get chatCommandGoalUpdated => 'Goal updated';

  @override
  String get chatCommandGoalPaused => 'Goal paused';

  @override
  String get chatCommandGoalResumed => 'Goal resumed';

  @override
  String get chatCommandCurrentGoal => 'Current goal';

  @override
  String get chatCommandGoalBlocked => 'Needs attention';

  @override
  String chatCommandGoalSummary(String title, String objective, String status, int rounds, int max) {
    return '$title\n$objective\n$status · Round $rounds/$max';
  }

  @override
  String get chatCommandFailed => 'Command failed';

  @override
  String get chatImageStorageDenied => 'Couldn’t save. Storage access is off.';

  @override
  String get chatImageCannotSave => 'Can’t save this image';

  @override
  String get chatImageDownloadFailed => 'Couldn’t download image. Try again.';

  @override
  String get chatImageSaveFailed => 'Couldn’t save. Try again.';

  @override
  String get chatImageSavedToPhotos => 'Saved to Photos';

  @override
  String get chatShareFailed => 'Couldn’t open sharing';

  @override
  String get chatSubmit => 'Submit';

  @override
  String get chatSelectText => 'Select text';

  @override
  String get chatRegenerate => 'Regenerate';

  @override
  String get chatPreviousReplyVersion => 'Previous reply version';

  @override
  String get chatNextReplyVersion => 'Next reply version';

  @override
  String get chatBranchFromHere => 'Branch here';

  @override
  String get chatEditAndResend => 'Edit and resend';

  @override
  String get chatRegenerateHint => 'Keep the original reply and switch versions in this chat.';

  @override
  String get chatBranchHint => 'Continue in a new chat. The original stays as is.';

  @override
  String get chatEditResendHint => 'Edit in the composer, then send to add a version. Add attachments again.';

  @override
  String get chatSaveToPhotos => 'Save to Photos';

  @override
  String get chatCopyAll => 'Copy all';

  @override
  String get chatRequestRetrying => 'Request failed, retrying';

  @override
  String chatRequestRetryAttempt(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Request failed, retrying (attempt $count)',
      one: 'Request failed, retrying (attempt 1)',
    );
    return '$_temp0';
  }

  @override
  String chatRequestRetryLimit(int count, int max) {
    return 'Request failed, retrying ($count/$max)';
  }

  @override
  String chatSubscriptionExpired(String name) {
    return '$name sign-in expired';
  }

  @override
  String get chatProviderKeyMissing => 'No API key set for this provider';

  @override
  String get chatDeepSeekKeyMissing => 'No DeepSeek API key yet';

  @override
  String get chatOutputLimitReached => 'Output limit reached';

  @override
  String get chatTurnBlocked => 'This turn was blocked';

  @override
  String get chatTurnEngineRestarted => 'The engine restarted, interrupting this turn';

  @override
  String get chatSignInAgain => 'Sign in again';

  @override
  String chatQuestionsTitle(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count questions for you',
      one: '1 question for you',
    );
    return '$_temp0';
  }

  @override
  String get chatOneQuestion => 'A question for you';

  @override
  String get chatMultipleChoices => 'Select any';

  @override
  String get chatCustomAnswer => 'Other answer';

  @override
  String get chatCustomAnswerHint => 'Type your answer';

  @override
  String chatQuoteSemantics(String text) {
    return 'Quote: $text';
  }

  @override
  String get chatRemoveQuote => 'Remove quote';

  @override
  String get chatReadOnlySubagent => 'One-shot subagent · View only';

  @override
  String get chatThinkingActive => 'Thinking';

  @override
  String get chatThinking => 'Thinking';

  @override
  String get chatTranslate => 'Translate';

  @override
  String get chatTranslationUnavailable => 'Translation unavailable';

  @override
  String get chatViewOriginal => 'View original';

  @override
  String get chatViewTranslation => 'View translation';

  @override
  String get chatTranslating => 'Translating';

  @override
  String chatToolFailures(String label, int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$label, $count failed',
      one: '$label, 1 failed',
    );
    return '$_temp0';
  }

  @override
  String get chatToolNeedsApproval => 'Approval needed to run';

  @override
  String get chatCommand => 'Command';

  @override
  String chatToolLineRange(int first, int last) {
    return ' · Lines $first⁠–⁠$last';
  }

  @override
  String get chatParameters => 'Parameters';

  @override
  String get chatOutput => 'Output';

  @override
  String get chatResult => 'Result';

  @override
  String get chatError => 'Error';

  @override
  String get chatChanges => 'Changes';

  @override
  String get chatContent => 'Content';

  @override
  String get chatNoOutput => 'No output';

  @override
  String get chatSearchIncomplete => 'Some folders couldn’t be read, so results may be incomplete';

  @override
  String get chatToolDeclined => 'This tool call was declined';

  @override
  String get chatToolRunning => 'Running…';

  @override
  String get chatNoDetails => 'No details yet';

  @override
  String chatOutputHiddenLines(int count, String shown) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$shown lines hidden',
      one: '1 line hidden',
    );
    return '$_temp0';
  }

  @override
  String chatOutputHiddenChars(String count) {
    return '$count characters hidden';
  }

  @override
  String chatOutputSummary(int count, String lines, String chars) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$lines lines', one: '1 line');
    return '$_temp0 · $chars characters';
  }

  @override
  String get chatOutputViewAll => 'View all';

  @override
  String get chatOutputCopyAll => 'Copy all';

  @override
  String get chatOutputCopied => 'Copied the full text';

  @override
  String get chatOutputToEnd => 'Jump to end';

  @override
  String get chatOutputToStart => 'Back to top';

  @override
  String get chatErrApiKey => 'API key is invalid or expired';

  @override
  String get chatErrForbidden => 'Credentials unavailable or permission denied';

  @override
  String get chatErrBalance => 'Insufficient balance';

  @override
  String get chatErrAccountQuota => 'Account quota used up';

  @override
  String get chatErrRateLimit => 'Too many requests. Try again later.';

  @override
  String get chatErrContextLength => 'Chat too long. If /compact fails, try a new chat or model.';

  @override
  String get chatErrModelUnavailable => 'Model service temporarily unavailable';

  @override
  String get chatErrModelTimeout => 'Model response timed out';

  @override
  String get chatErrModelConnection => 'Couldn’t reach the model service';

  @override
  String get chatErrModelEmpty => 'The model returned no content';

  @override
  String get chatErrEngineOutdated => 'This model needs a newer engine';

  @override
  String get chatErrModelUnsupported => 'This model isn’t available';

  @override
  String get chatSwitchModel => 'Switch model';

  @override
  String get chatErrTurn => 'Something went wrong this turn';

  @override
  String chatTurnSteps(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count steps', one: '1 step');
    return '$_temp0';
  }

  @override
  String chatTurnFootnoteSemantics(String summary) {
    return 'This turn: $summary, view turn trajectory';
  }

  @override
  String chatTurnToolCalls(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tool calls', one: '1 tool call');
    return '$_temp0';
  }

  @override
  String chatTurnMessages(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count messages', one: '1 message');
    return '$_temp0';
  }

  @override
  String chatTurnThoughts(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count thinking blocks',
      one: '1 thinking block',
    );
    return '$_temp0';
  }

  @override
  String get chatMe => 'Me';

  @override
  String chatGoalSemantics(String objective) {
    return 'Goal, $objective';
  }

  @override
  String chatGoalStateSemantics(String objective, String state) {
    return 'Goal, $objective, $state';
  }

  @override
  String chatTodoItemSemantics(String content, String state) {
    return '$content, $state';
  }

  @override
  String chatMentionSemantics(String kind, String label) {
    return '$kind: $label';
  }

  @override
  String chatArtifactSemantics(String name, String description) {
    return '$name, $description';
  }

  @override
  String get chatTimeline => 'Timeline';

  @override
  String chatTimelineSemantics(String title, String percent) {
    return 'Timeline: $title, $percent done';
  }

  @override
  String get chatTimelineTasks => 'Tasks';

  @override
  String get chatTimelineReports => 'Reports';

  @override
  String get chatTimelineEmpty => 'No task tree yet';

  @override
  String chatTimelineBlockedBy(String reason) {
    return 'Blocked: $reason';
  }

  @override
  String get chatTimelineUncertain => 'Still uncertain';

  @override
  String get chatTimelineForYou => 'For you to do';

  @override
  String get chatTimelineDone => 'Done';

  @override
  String get chatTimelineActive => 'In progress';

  @override
  String get chatTimelinePending => 'Not started';

  @override
  String get chatTimelineBlocked => 'Blocked';

  @override
  String chatTimelineReportMinutes(int minutes) {
    return '$minutes min';
  }

  @override
  String chatTimelineReportHours(int hours) {
    String _temp0 = intl.Intl.pluralLogic(hours, locale: localeName, other: '$hours hours', one: '1 hour');
    return '$_temp0';
  }

  @override
  String get chatTimelineNow => 'Now';

  @override
  String chatTimelineUpdated(String when) {
    return 'updated $when';
  }

  @override
  String chatTimelineShare(String percent) {
    return '$percent of its group';
  }

  @override
  String chatTimelineTaskCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tasks', one: '1 task');
    return '$_temp0';
  }

  @override
  String get chatTimelineAsk => 'For you';

  @override
  String get chatTimelinePaused => 'Paused';

  @override
  String get chatTimelinePause => 'Pause';

  @override
  String get chatTimelineResume => 'Resume';

  @override
  String get chatTimelinePausePlan => 'Pause the whole plan';

  @override
  String get chatTimelineResumePlan => 'Resume the whole plan';

  @override
  String get chatTimelinePauseHint => 'DSH stops at a safe point and keeps the progress made';

  @override
  String get chatTimelineResumeHint => 'DSH picks up where it stopped';

  @override
  String get chatTimelineDiscuss => 'Note';

  @override
  String get chatTimelineDiscussHint => 'Saved on the timeline; DSH reads and replies at a safe point';

  @override
  String get chatTimelinePriority => 'Priority';

  @override
  String get chatTimelinePriorityNone => 'None';

  @override
  String get chatTimelineActions => 'More actions';

  @override
  String chatTimelineAbout(String title) {
    return 'About “$title”';
  }

  @override
  String get chatTimelineNoteHint => 'What should DSH know…';

  @override
  String get chatTimelineNoteSend => 'Send';

  @override
  String get chatTimelineYou => 'You';

  @override
  String get chatTimelineAsked => 'DSH will act on it at a safe point';

  @override
  String get chatTimelineNoted => 'Note sent to DSH';

  @override
  String get chatTimelineSavedOnly => 'Saved on the timeline, but DSH wasn’t told. You can tell it again later';

  @override
  String get chatTimelineUnavailable => 'This host can’t change the timeline from the phone';

  @override
  String get chatTimelineEditFailed => 'That didn’t go through. Try again';

  @override
  String get chatTimelineReceiptWaiting => 'Waiting for DSH';

  @override
  String get chatTimelineReceiptSending => 'Sending';

  @override
  String get chatTimelineReceiptUnknown => 'May not have arrived';

  @override
  String get chatTimelineOutcomeApplied => 'Done';

  @override
  String get chatTimelineOutcomeCompleted => 'Completed';

  @override
  String get chatTimelineOutcomeAnswered => 'Answered';

  @override
  String get chatTimelineOutcomeUnavailable => 'Couldn’t be done';

  @override
  String get chatTimelineOutcomeSuperseded => 'Replaced by a newer request';

  @override
  String get chatTimelineMsgControls => 'Work controls';

  @override
  String get chatTimelineMsgNotes => 'Discussion';

  @override
  String get chatTimelineMsgTask => 'Task';

  @override
  String get chatTimelineMsgPlan => 'Plan';

  @override
  String get chatTimelineMsgLatest => 'Latest update';

  @override
  String get chatTimelineMsgDetails => 'Details';

  @override
  String get chatTimelineMsgReference => 'Reply reference';

  @override
  String get chatTimelineMsgPause =>
      'At a safe checkpoint, pause active and pending tasks in this scope and record why. Keep saved progress and existing blockers. Continue other requested work if any, or finish the turn.';

  @override
  String get chatTimelineMsgResume =>
      'Continue the selected work, preserving progress. Check blocked dependencies and activate an eligible leaf before working.';

  @override
  String get chatTimelineMsgControlReply =>
      'Record any task state changes. Use the reply reference with timeline_reply to report the outcome or blocker.';

  @override
  String get chatTimelineMsgNoteRequest =>
      'At a safe checkpoint, address the user’s message. Save the outcome with timeline_reply using the reply reference, then continue ongoing work.';

  @override
  String get chatTimelineMsgUserNote => 'User message';

  @override
  String get chatTimelineChronicle => 'Chronicle';

  @override
  String get chatTimelineChronicleAll => 'All';

  @override
  String get chatTimelineChronicleReports => 'Reports';

  @override
  String get chatTimelineChronicleMilestones => 'Task updates';

  @override
  String get chatTimelineChronicleDiscussions => 'Discussions';

  @override
  String get chatTimelineChronicleEmpty => 'Nothing here yet';

  @override
  String chatTimelineCalls(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count calls', one: '1 call');
    return '$_temp0';
  }

  @override
  String chatTimelineMoved(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tasks moved', one: '1 task moved');
    return '$_temp0';
  }

  @override
  String chatTimelineHiatus(String span) {
    return 'Idle $span';
  }

  @override
  String chatTimelineShowMore(int count) {
    return '$count more';
  }

  @override
  String get chatTimelineShowLess => 'Show less';

  @override
  String get chatTimelineReadMore => 'Read all';

  @override
  String get chatTimelineChildReports => 'Child reports';

  @override
  String chatTimelineInspectRollup(String levels) {
    return 'Child reports ($levels)';
  }

  @override
  String get chatTimelineAwaitingReply => 'Waiting for DSH';

  @override
  String get chatTimelineOpenDetails => 'Details';

  @override
  String get chatTimelineHistory => 'History';

  @override
  String get chatTimelineRelatedReports => 'Related reports';

  @override
  String get chatTimelineSubtasks => 'Subtasks';

  @override
  String get chatTimelineDescription => 'Description';

  @override
  String get chatTimelineDetailsText => 'Details';

  @override
  String get chatTimelineLatestNote => 'Latest note';

  @override
  String get chatTimelineUnits => 'Done';

  @override
  String get chatTimelineWeight => 'Weight';

  @override
  String get chatTimelineMode => 'Order';

  @override
  String get chatTimelineSerial => 'One by one';

  @override
  String get chatTimelineParallel => 'In parallel';

  @override
  String get chatTimelineCreated => 'Created';

  @override
  String get chatTimelineLastUpdate => 'Updated';

  @override
  String get chatTimelineActiveWindow => 'Active';

  @override
  String get chatTimelineCoverage => 'Covers';

  @override
  String get chatTimelineWorked => 'Worked';

  @override
  String chatTimelineWorkedFor(String span) {
    return 'worked $span';
  }

  @override
  String get chatTimelineToolCalls => 'Tool calls';

  @override
  String get chatTimelineCadence => 'Cadence';

  @override
  String get chatTimelineProgressLines => 'Progress';

  @override
  String get chatTimelineWindowTasks => 'Tasks moved in this period';

  @override
  String chatTimelineAllNotes(int count) {
    return 'All $count discussions';
  }

  @override
  String chatTimelineReportError(String error) {
    return 'The latest report failed: $error';
  }

  @override
  String get chatTimelineGone => 'This is no longer in the Timeline';

  @override
  String chatTimelineRenamed(String title) {
    return 'Then called “$title”';
  }

  @override
  String get chatTimelineMsgReport => 'Report';

  @override
  String get chatTimelineMsgProgress => 'Progress';

  @override
  String get chatTimelineMsgUncertain => 'Open questions';

  @override
  String get chatTimelineMsgUserActions => 'Things you can do';

  @override
  String chatTimelineSpanDays(int days, int hours) {
    return '${days}d ${hours}h';
  }

  @override
  String chatTimelineSpanDaysOnly(int days) {
    String _temp0 = intl.Intl.pluralLogic(days, locale: localeName, other: '$days days', one: '1 day');
    return '$_temp0';
  }

  @override
  String get chatRetrying => 'Retrying…';

  @override
  String get chatContinuing => 'Continuing…';

  @override
  String get chatHtmlPage => 'Web page';

  @override
  String chatHtmlFixMessage(String title, String errors) {
    return 'The page “$title” hit errors:\n$errors\nPlease fix them and give the complete HTML again.';
  }

  @override
  String get agentCliConfigured => 'CLI configured';

  @override
  String get agentStartLogin => 'Start sign-in';

  @override
  String get agentStartQwen => 'Sign in to Qwen Subscription';

  @override
  String get agentLoginLinkHint =>
      'A new terminal will open. Follow the CLI prompts, then open or copy the authorization link.';

  @override
  String get agentHeadlessLoginTitle => 'Headless / remote sign-in command (run manually in a terminal)';

  @override
  String get commonCancel => 'Cancel';

  @override
  String get commonRetry => 'Retry';

  @override
  String get commonClose => 'Close';

  @override
  String get commonCopied => 'Copied';

  @override
  String get commonSave => 'Save';

  @override
  String get commonSettings => 'Settings';

  @override
  String get commonBack => 'Back';

  @override
  String get commonCopy => 'Copy';

  @override
  String get commonDone => 'Done';

  @override
  String get commonDelete => 'Delete';

  @override
  String get commonInstall => 'Install';

  @override
  String get commonShare => 'Share';

  @override
  String get commonAdd => 'Add';

  @override
  String get commonEdit => 'Edit';

  @override
  String get commonClear => 'Clear';

  @override
  String get commonCollapse => 'Show less';

  @override
  String get commonEnable => 'Enable';

  @override
  String get commonOpen => 'Open';

  @override
  String get commonDetails => 'Details';

  @override
  String get commonMore => 'More';

  @override
  String get numberRange => '{min}–{max}';

  @override
  String get moveUp => 'Move up';

  @override
  String get moveDown => 'Move down';

  @override
  String peerRoomAbout(String task, String text) {
    return '“$task”: $text';
  }

  @override
  String peerRoomChronicleMore(int count) {
    return '$count earlier';
  }

  @override
  String get peerRoomNobody => 'Nobody yet';

  @override
  String get peerRoomYourCall => 'Your call';

  @override
  String get commonNoResults => 'No results';

  @override
  String get commonCreate => 'Create';

  @override
  String get commonSend => 'Send';

  @override
  String get commonStop => 'Stop';

  @override
  String get commonPaste => 'Paste';

  @override
  String get commonHide => 'Hide';

  @override
  String get commonLater => 'Later';

  @override
  String get commonConfirm => 'Confirm';

  @override
  String get commonRename => 'Rename';

  @override
  String get commonContinue => 'Continue';

  @override
  String get commonNotSet => 'Not set';

  @override
  String get commonDefault => 'Default';

  @override
  String get commonSaved => 'Saved';

  @override
  String get commonSaveFailed => 'Couldn’t save';

  @override
  String get commonSaveFailedRetry => 'Couldn’t save. Try again.';

  @override
  String get commonFailedTryAgain => 'Something went wrong. Try again.';

  @override
  String get commonEngineUnreachable => 'Can’t reach the engine';

  @override
  String get commonStorageFull => 'Not enough storage';

  @override
  String get commonConnectionFailed => 'Couldn’t connect';

  @override
  String get commonCopyLink => 'Copy link';

  @override
  String get commonOpenWith => 'Open in another app';

  @override
  String get commonOpenInWeb => 'Open in DSH Web';

  @override
  String get commonUntitledChat => 'Untitled chat';

  @override
  String get commonNewChat => 'New chat';

  @override
  String get commonYesterday => 'Yesterday';

  @override
  String get commonSignedIn => 'Signed in';

  @override
  String get commonSignIn => 'Sign in';

  @override
  String get commonSignOut => 'Sign out';

  @override
  String get commonThisPhone => 'This phone';

  @override
  String get commonRemoteHost => 'Remote host';

  @override
  String get commonWeb => 'Web';

  @override
  String get commonFollowSystem => 'System';

  @override
  String get commonLight => 'Light';

  @override
  String get commonDark => 'Dark';

  @override
  String get commonInProgress => 'In progress';

  @override
  String get commonCompleted => 'Completed';

  @override
  String get commonStopped => 'Stopped';

  @override
  String get commonCancelled => 'Cancelled';

  @override
  String get commonRunning => 'Running';

  @override
  String get commonPaused => 'Paused';

  @override
  String get commonDeclined => 'Declined';

  @override
  String get commonFailed => 'Failed';

  @override
  String get commonStopping => 'Stopping';

  @override
  String get commonWaitingApproval => 'Needs approval';

  @override
  String get commonWaitingAnswer => 'Needs your answer';

  @override
  String get commonNotConnected => 'Not connected';

  @override
  String get commonInstalled => 'Installed';

  @override
  String get commonName => 'Name';

  @override
  String get commonStatus => 'Status';

  @override
  String get commonVersion => 'Version';

  @override
  String get commonOther => 'Other';

  @override
  String get commonPin => 'Pin';

  @override
  String get commonReply => 'Reply';

  @override
  String get commonUpdate => 'Update';

  @override
  String get commonViewLogs => 'View logs';

  @override
  String commonItemCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count items', one: '1 item');
    return '$_temp0';
  }

  @override
  String commonMonthDay(String month, int day) {
    String _temp0 = intl.Intl.selectLogic(month, {
      '1': 'Jan',
      '2': 'Feb',
      '3': 'Mar',
      '4': 'Apr',
      '5': 'May',
      '6': 'Jun',
      '7': 'Jul',
      '8': 'Aug',
      '9': 'Sep',
      '10': 'Oct',
      '11': 'Nov',
      '12': 'Dec',
      'other': '$month',
    });
    return '$_temp0 $day';
  }

  @override
  String peerMsgAnsweredInRoom(String room) {
    return 'answered in “$room”';
  }

  @override
  String peerMsgAssignedInRoom(String room) {
    return 'assigned a task in “$room”';
  }

  @override
  String get peerMsgCompletedTask => 'completed';

  @override
  String peerMsgContextNews(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count updates', one: '1 update');
    return '$_temp0';
  }

  @override
  String peerMsgContextRoom(String room) {
    return '“$room”';
  }

  @override
  String peerMsgContextTasks(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tasks', one: '1 task');
    return '$_temp0';
  }

  @override
  String peerMsgEachAlone(String room) {
    return 'each alone in “$room”';
  }

  @override
  String get peerMsgEmptyReply => 'Finished without saying anything';

  @override
  String get peerMsgFinalReview => 'all done · review';

  @override
  String get peerMsgFinalReviewBody =>
      'All tasks are done. Check that the whole holds together and summarize the result.';

  @override
  String peerMsgInRoomToAll(String room) {
    return 'in “$room”';
  }

  @override
  String peerMsgInRoomToYou(String room) {
    return 'to you in “$room”';
  }

  @override
  String get peerMsgNotice => 'Hive message';

  @override
  String peerMsgOpenedRoom(String room) {
    return 'opened “$room”';
  }

  @override
  String get peerMsgSessionReset => 'New session started for this room';

  @override
  String get peerMsgSynthesize => 'synthesize';

  @override
  String get peerMsgTaskAssigned => 'task assigned';

  @override
  String peerMsgTaskDoingBy(String who) {
    return '$who working';
  }

  @override
  String peerMsgTaskDoneBy(String who) {
    return 'done by $who';
  }

  @override
  String get peerMsgTaskOffer => 'free task';

  @override
  String get peerMsgTaskRefusedNote => 'The previous action wasn\'t allowed; try another way or ask';

  @override
  String get peerMsgTaskReminder => 'reminder';

  @override
  String get peerMsgTaskYours => 'yours';

  @override
  String get peerMsgTookOver => 'took over';

  @override
  String get peerRoomTitle => 'Hive';

  @override
  String get peerAllDone => 'All done';

  @override
  String get computerThisComputer => 'This computer';

  @override
  String computerErrUnknown(String name) {
    return '$name no longer knows this device; it may have been removed there. Scan its code again to pair.';
  }

  @override
  String computerErrVersion(String name) {
    return '$name runs a version this app cannot talk to. Update both.';
  }

  @override
  String computerErrUnreachable(String name) {
    return 'Cannot reach $name. Make sure it is on and on the same network as this device.';
  }

  @override
  String get computerNoDshTitle =>
      'This computer has no DSH. Its other agents and the hive work as usual; conversations and files need DSH.';

  @override
  String get computerDshIdleTitle =>
      'DSH is not running. Other agents and the hive work as usual; chats and files need it started.';

  @override
  String get computerNoChatsYet => 'Chats appear here once DSH runs';

  @override
  String get computerStartDsh => 'Start DSH';

  @override
  String get computerInstallDsh => 'Install DSH';

  @override
  String computerDshFailed(String error) {
    return 'DSH did not start: $error';
  }

  @override
  String get computerSectionTitle => 'Computers';

  @override
  String get computerSectionFooter =>
      'Computers with DSH Pocket for desktop: scan the pairing code it shows. No account or SSH needed.';

  @override
  String get computerPairEntry => 'Pair a computer by scanning';

  @override
  String get computerPairSubtitle => 'Scan the code DSH Pocket shows on the computer, or paste its pairing link';

  @override
  String get computerPairAddress => 'Address';

  @override
  String get computerPairHint => 'Pair only your own computer: this link gives this device all of its agents.';

  @override
  String get computerPairErrNotLink => 'That is not a computer\'s pairing link.';

  @override
  String get computerPairErrExpired => 'The code has expired or was used already. Make a new one on the computer.';

  @override
  String get computerPairErrUnreachable =>
      'Cannot reach this computer. Make sure it is on and on the same network as this device.';

  @override
  String get computerPairErrRefused =>
      'The computer refused to pair (incompatible version, or it does not know this code).';

  @override
  String computerRemoveTitle(String name) {
    return 'Remove $name?';
  }

  @override
  String get computerRemoveBody =>
      'This device will no longer connect to it; pair again to reconnect. The record on the computer is not deleted for you.';

  @override
  String get computerRemove => 'Remove';

  @override
  String get computerRename => 'Name';

  @override
  String get coreToolSessionSearch => 'Search conversations';

  @override
  String get coreToolSessionTrace => 'Trace conversation';

  @override
  String get coreToolSessionRead => 'Read conversation event';

  @override
  String get coreToolSessionSend => 'Send to conversation';

  @override
  String get coreToolInspect => 'Inspect Cordis';

  @override
  String get coreToolHost => 'Switch host';

  @override
  String coreToolDelivered(String id) {
    return 'Delivered · $id';
  }

  @override
  String get coreToolSchemas => 'View interface definitions';

  @override
  String get jobTerminalInput => 'Terminal input';

  @override
  String get coreEnterWorktree => 'Enter worktree';

  @override
  String get coreExitWorktree => 'Leave worktree';

  @override
  String get coreReadUserTerminal => 'Read user terminal';

  @override
  String get coreListUserTerminals => 'List user terminals';

  @override
  String get coreWorktreeCreated => 'Created worktree';

  @override
  String get coreWorktreeReused => 'Reused worktree';

  @override
  String coreTerminalLines(int count) {
    return '$count lines';
  }

  @override
  String coreWorktreePath(String value) {
    return 'Worktree · $value';
  }

  @override
  String coreWorktreeBranch(String value) {
    return 'Branch · $value';
  }

  @override
  String coreWorktreeBase(String value) {
    return 'Base commit · $value';
  }

  @override
  String coreWorktreeRepository(String value) {
    return 'Repository · $value';
  }

  @override
  String get dshCredentialImport => 'Import from DSH';

  @override
  String get dshCredentialFailed => 'Import failed; select a credential again';

  @override
  String get dshCredentialChooseAgents => 'Select target agents first';

  @override
  String get dshCredentialSearchHint => 'Search credential identifiers';

  @override
  String get dshCredentialEmpty => 'No DSH credential identifiers available on this Host';

  @override
  String get dshCredentialNoMatches => 'No matching credential identifiers';

  @override
  String get dshCredentialStepRef => 'Select a credential';

  @override
  String get dshCredentialStepService => 'Select a service or full API endpoint';

  @override
  String get dshCredentialCustomEndpoint => 'Enter the API address and protocol manually';

  @override
  String get dshCredentialConfirmTitle => 'Confirm credential import';

  @override
  String get dshCredentialConfirmBody =>
      'This credential will be copied to the channel and used to call these API endpoints for the selected agents:';

  @override
  String get dshCredentialRefLabel => 'Credential';

  @override
  String get dshCredentialAgentsLabel => 'Selected agents';

  @override
  String get dshCredentialGeminiDefault => 'Official Google Gemini API';

  @override
  String get desktopChats => 'Chats';

  @override
  String get desktopDevices => 'Devices';

  @override
  String get desktopAgents => 'Agents';

  @override
  String get desktopFoldSidebar => 'Hide sidebar';

  @override
  String get desktopUnfoldSidebar => 'Show sidebar';

  @override
  String get desktopResizeSidebar => 'Drag to resize the sidebar';

  @override
  String get desktopMinimize => 'Minimize';

  @override
  String get desktopMaximize => 'Maximize';

  @override
  String get desktopRestore => 'Restore';

  @override
  String get desktopClose => 'Close';

  @override
  String get desktopRecent => 'Recent';

  @override
  String get desktopThisComputer => 'This computer';

  @override
  String get desktopStarting => 'Starting';

  @override
  String get desktopFailed => 'Not running';

  @override
  String get desktopFailedText => 'The host on this computer didn\'t start';

  @override
  String desktopDevicesOnline(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count devices online',
      one: '1 device online',
    );
    return '$_temp0';
  }

  @override
  String get desktopNoDeviceOnline => 'No device online';

  @override
  String get desktopShortcuts => 'Keyboard shortcuts';

  @override
  String get desktopKeySearch => 'Search chats';

  @override
  String get desktopKeyNewChat => 'New chat';

  @override
  String get desktopKeySections => 'Chats, Hive, Devices, Agents';

  @override
  String get desktopKeySidebar => 'Hide or show the sidebar';

  @override
  String get desktopKeySettings => 'Settings';

  @override
  String get desktopKeyBack => 'Back';

  @override
  String get desktopKeySend => 'Send';

  @override
  String get desktopKeyNewLine => 'New line';

  @override
  String get desktopKeyHelp => 'Shortcuts';

  @override
  String get desktopRenameComputer => 'Rename this computer';

  @override
  String get desktopComputerName => 'Computer name';

  @override
  String get desktopPairTitle => 'Connect a phone';

  @override
  String get desktopPairHint => 'Scan with DSH Pocket on your phone';

  @override
  String desktopPairExpires(String time) {
    return 'Expires in $time';
  }

  @override
  String get desktopPairExpired => 'Expired';

  @override
  String get desktopPairRenew => 'New code';

  @override
  String get desktopPairCopy => 'Copy link';

  @override
  String get desktopPaired => 'Connected';

  @override
  String get desktopPairAnother => 'Connect another';

  @override
  String get desktopDevicesKnown => 'Paired devices';

  @override
  String get desktopDevicesKnownHint => 'They can reach the agents on this computer';

  @override
  String get desktopDevicesNone => 'No devices yet';

  @override
  String get desktopDevicesNoneHint => 'Scan the code to connect a phone';

  @override
  String get desktopOnline => 'Online';

  @override
  String get desktopAway => 'Offline';

  @override
  String desktopAwaySince(String ago) {
    return 'Offline · $ago';
  }

  @override
  String get desktopPathLan => 'Local network';

  @override
  String get desktopPathP2p => 'Direct';

  @override
  String get desktopPathRelay => 'Relay';

  @override
  String get desktopRemove => 'Remove';

  @override
  String desktopRemoveAsk(String name) {
    return 'Remove “$name”?';
  }

  @override
  String get desktopRemoveText => 'It disconnects at once; scan again to reconnect';

  @override
  String get desktopJoin => 'Join another computer';

  @override
  String get desktopJoinHint => 'Paste that computer\'s pairing link';

  @override
  String get desktopJoinAction => 'Join';

  @override
  String get desktopJoinFailed => 'Couldn\'t join; the link may have expired';

  @override
  String get desktopHiveRooms => 'Rooms';

  @override
  String get desktopHiveActivity => 'Activity';

  @override
  String get desktopDshRunning => 'Running';

  @override
  String get desktopDshFound => 'Found';

  @override
  String get desktopNeedsPart => 'Needs one component';

  @override
  String get desktopWelcome => 'Welcome to DSH Pocket';

  @override
  String get desktopWelcomeText => 'First what this computer has, then your phone';

  @override
  String get desktopStepComputer => 'This computer';

  @override
  String get desktopStepPhone => 'Phone';

  @override
  String get desktopStepStart => 'Start';

  @override
  String get desktopScanTitle => 'Agents on this computer';

  @override
  String get desktopScanText => 'Each one found works here and with your phone';

  @override
  String get desktopScanLooking => 'Looking…';

  @override
  String get desktopCanInstall => 'Can be installed';

  @override
  String get desktopSignIn => 'Sign in';

  @override
  String get desktopNext => 'Next';

  @override
  String get desktopSkip => 'Skip';

  @override
  String get desktopStart => 'Start';

  @override
  String get desktopPhoneTitle => 'Connect your phone';

  @override
  String get desktopReadyTitle => 'All set';

  @override
  String get desktopReadyText => 'Connect a phone later in Devices';

  @override
  String desktopReadyAgents(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count agents ready',
      one: '1 agent ready',
    );
    return '$_temp0';
  }

  @override
  String desktopReadyPhone(String name) {
    return '$name connected';
  }

  @override
  String get desktopTipSteer => 'While it works, right-click Send to steer, queue or interrupt';

  @override
  String get desktopTipReplyMenu => 'Right-click a reply to copy, quote or regenerate it';

  @override
  String get desktopTipEditResend => 'Right-click your message to edit and resend — the original stays';

  @override
  String get desktopTipDrawerMenu => 'Right-click a chat in the sidebar to pin, rename or archive it';

  @override
  String get desktopTipCopyPath => 'Right-click a file in a changes card to copy its path';

  @override
  String get desktopTipShortcuts => 'Enter sends, Shift+Enter adds a line — press Ctrl+/ for all shortcuts';

  @override
  String get desktopTipSearch => 'Press Ctrl+K to search chats, then use arrows and Enter to open';

  @override
  String get desktopAgentRunningHintBusy => 'Working · right-click send to interrupt';

  @override
  String get desktopActivityTipSpeed => 'Right-click pill for live speed';

  @override
  String get desktopActivityTipSendModes => 'Right-click Send to queue/stop';

  @override
  String get desktopActivityTipFork => 'Right-click reply to fork/retry';

  @override
  String get desktopActivityTipEditResend => 'Right-click message to edit';

  @override
  String get desktopActivityTipSearch => 'Press Ctrl+K to search chats';

  @override
  String get desktopActivityTipShortcuts => 'Press Ctrl+/ for all shortcuts';

  @override
  String get desktopFirewallMissingTitle => 'Allow local network access';

  @override
  String get desktopFirewallMissingBody =>
      'For phones on the same Wi-Fi to find this computer, Windows needs to allow the DSH Pocket host on private networks (one-time confirmation).';

  @override
  String get desktopFirewallMissingAction => 'Allow in Firewall';

  @override
  String get desktopFirewallBlockedTitle => 'Blocked by Windows Firewall';

  @override
  String get desktopFirewallBlockedBody =>
      'A Windows Firewall block rule is stopping phones on the same Wi-Fi from finding this computer. Confirm to replace it with a private-network allow rule.';

  @override
  String get desktopFirewallBlockedAction => 'Fix Firewall Rule';

  @override
  String get desktopFirewallAllowing => 'Waiting for confirmation…';

  @override
  String get desktopFirewallCancelled =>
      'Confirmation cancelled. This computer works as usual, though phones on Wi-Fi can’t connect yet — you can try again anytime.';

  @override
  String get desktopFirewallFailed => 'Couldn’t add the firewall rule. Please try again.';

  @override
  String get desktopCloseToTray => 'Minimize to tray on close';

  @override
  String get desktopCloseToTrayHint => 'Keep the host running in the tray; turn off to quit when closing the window';

  @override
  String get desktopFeelSoundsHint =>
      'Short sounds when you send, when a reply finishes or stops, for approvals, questions, errors and switches';

  @override
  String get desktopEnterSends => 'Send with Enter';

  @override
  String get desktopEnterSendsHint =>
      'When on, Enter sends and Shift+Enter inserts a new line. When off, Ctrl/⌘+Enter sends.';

  @override
  String get desktopSoundsSection => 'Sounds';

  @override
  String get desktopWindowTrayOpen => 'Open';

  @override
  String get desktopWindowTrayPair => 'Pair a phone';

  @override
  String get desktopWindowTrayQuit => 'Quit';

  @override
  String get desktopWindowTrayTip => 'DSH Pocket';

  @override
  String get automaticDiagnosticsRecover => 'Recover local records';

  @override
  String get automaticDiagnosticsRecoverHint =>
      'Restores local analysis records only—skips past failures and won’t resend old requests.';

  @override
  String get automaticDiagnosticsTitle => 'Automatic failure analysis';

  @override
  String get automaticDiagnosticsHint =>
      'Off by default. Sends only locally in the foreground when ready; identical failures merge for 24h. Turning off stops new requests; sent data can’t be retracted.';

  @override
  String get automaticDiagnosticsConsentTitle => 'Enable automatic failure analysis?';

  @override
  String get automaticDiagnosticsConsent =>
      'When something breaks, the app sends redacted version, device, runtime, error, voice-stage, and exit details to your local model provider (model charges may apply). Never includes chats, recordings, credentials, or raw logs.\n\nReports open in a separate read-only chat without interrupting you, auto-fixing, or posting to GitHub. Turning off or switching hosts stops new runs; sent data can’t be retracted.';

  @override
  String get automaticDiagnosticsEnable => 'Agree and enable';

  @override
  String get automaticDiagnosticsOff => 'Off';

  @override
  String get automaticDiagnosticsWaiting => 'Waiting for local engine in foreground';

  @override
  String get automaticDiagnosticsReady => 'Enabled; waiting for a new failure';

  @override
  String get automaticDiagnosticsCollecting => 'Gathering failure details';

  @override
  String get automaticDiagnosticsAnalyzing => 'Analyzing in a separate chat (up to 2 min)';

  @override
  String get automaticDiagnosticsComplete => 'Analysis complete';

  @override
  String get automaticDiagnosticsCancelled => 'Analysis stopped; won’t auto-retry';

  @override
  String get automaticDiagnosticsFailed => 'Analysis failed; won’t auto-retry';

  @override
  String get automaticDiagnosticsStoreFailed => 'Couldn’t save diagnostics state; auto-analysis paused';

  @override
  String get automaticDiagnosticsCancelFailed => 'Couldn’t stop it—open the report chat to stop manually';

  @override
  String get automaticDiagnosticsViewReport => 'View latest analysis conversation';

  @override
  String get automaticDiagnosticsReportHint => 'Tap to view without interrupting your chat (may still be running).';

  @override
  String get automaticDiagnosticsReportTitle => 'Automatic failure analysis report';

  @override
  String get systemImeTitle => 'System input-method diagnostics';

  @override
  String get systemImeOhosTitle => 'This app\'s keyboard geometry';

  @override
  String get systemImeOhosCollect => 'Export recent keyboard geometry';

  @override
  String get systemImeOhosPrivacy =>
      'Reproduce the issue first. Captures only the last 120s of keyboard visibility, height, and insets (up to 64 entries)—no typed text or system IME logs.';

  @override
  String get systemImeOhosUnavailable => 'Main window unavailable—switch back to a chat and retry';

  @override
  String get systemImeCollect => 'Capture recent events';

  @override
  String get systemImePrivacy =>
      'Reproduce first; each capture requires native confirmation. Reads only fixed events from the last 120s (up to 64)—no typed text, raw logs, or auto-requested permissions.';

  @override
  String get systemImeEvidenceLimits =>
      'Note: show/hide requests don’t guarantee keyboard visibility, and empty or failed captures don’t prove things are fine.';

  @override
  String get systemImeNotCollected => 'Not collected';

  @override
  String get systemImeCollecting => 'Waiting for confirmation or capture…';

  @override
  String get systemImeRetained => 'Evidence retained';

  @override
  String get systemImeNoEvents => 'No matching events found';

  @override
  String get systemImeUnavailable => 'No active privileged channel selected';

  @override
  String get systemImeUnsupported => 'This version or channel does not support capture';

  @override
  String get systemImeDenied => 'This attempt was not approved';

  @override
  String get systemImeCancelled => 'This attempt was cancelled';

  @override
  String get systemImeBusy => 'Channel busy; try again later';

  @override
  String get systemImeTimeout => 'Capture timed out; try again';

  @override
  String get systemImeLimitExceeded => 'Capture limit exceeded; no events retained';

  @override
  String get systemImeFailed => 'Capture failed or response was invalid';

  @override
  String get systemImeEventCount => 'Retained events';

  @override
  String get systemImeCapturedAt => 'Captured at';

  @override
  String get systemImePermissions => 'Phone-control permissions (optional)';

  @override
  String get systemImePermissionsHint =>
      'Optional—no need to enable a privileged channel just for diagnostics, and prior permissions don’t auto-approve this capture.';

  @override
  String get systemImeClear => 'Clear evidence and cancel capture';

  @override
  String get systemImeMemory =>
      'Stored in memory only (cleared on restart; new captures overwrite old ones). Included only when you manually ask AI to diagnose or export a ZIP; clearing doesn’t remove exported files.';

  @override
  String get engineNewChatDefaultsLast => 'New chat defaults (last choice)';

  @override
  String get engineNewChatDefaultsFixed => 'New chat defaults (fixed)';

  @override
  String get engineNewChatUseLast => 'Last choice';

  @override
  String get engineNewChatUseFixed => 'Fixed default';

  @override
  String get engineNewChatDefaultsHint =>
      'Saved on this host; applies only to new chats’ model and thinking effort.\n\nPermissions keep their own default and never inherit temporary grants.';

  @override
  String get engineNewChatDefaultsLegacy =>
      'This engine only remembers your last choice—fixed defaults aren’t supported, and saves on switch can’t be confirmed.';

  @override
  String get engineNewChatDefaultsUnsupported => 'This host has no editable default model settings';

  @override
  String get engineNewChatDefaultsSelectionUnavailable =>
      'This model or thinking effort is no longer available. Choose again.';

  @override
  String get engineNewChatDefaultsInheritedEffort =>
      'Host base config sets a thinking effort that can’t be cleared here for non-thinking models. Update the host config first.';

  @override
  String get engineNewChatDefaultsSaving => 'Saving and confirming defaults…';

  @override
  String get engineNewChatDefaultsUnconfirmed =>
      'Couldn’t verify all defaults—host config or another client may have changed them. Refresh to check model and thinking effort.';

  @override
  String get engineModelDefaultSaveFailed =>
      'Switched model for this chat, but failed to save new-chat defaults. Retry in Settings › Models.';

  @override
  String get engineAccountSignedIn => 'Signed in to DeepSeek';

  @override
  String get engineAccountSignOutTitle => 'Sign out of DeepSeek?';

  @override
  String get engineAccountSignOutBusy =>
      'Signing out will immediately interrupt active tasks using account models. Your chats and files stay.';

  @override
  String get engineAccountSignOutBody =>
      'Account models will stop working. Your chats, files, and API key stay, and you can sign in again anytime.';

  @override
  String get engineAccountSignOutUnknown =>
      'Can’t check for active account-model tasks; if any are running, signing out will interrupt them.';

  @override
  String get engineAccountSignOutFailed => 'Couldn’t sign out. Try again later.';

  @override
  String get engineAccountTitle => 'Account';

  @override
  String get engineAccountRefresh => 'Refresh';

  @override
  String get engineAccountDeepSeek => 'DeepSeek account';

  @override
  String get engineAccountProfileUnavailable => 'Can’t load account details right now';

  @override
  String get engineAccountBalance => 'Balance';

  @override
  String get engineAccountBalanceHint => 'Account models are charged to your balance';

  @override
  String get engineAccountBalanceEngineOff => 'Start the engine to see your balance';

  @override
  String get engineAccountTopUp => 'Top up';

  @override
  String get engineAccountUsageDetails => 'Usage details';

  @override
  String get engineAccountToppedUpBalance => 'Topped-up balance';

  @override
  String get engineAccountGrantedBalance => 'Granted balance';

  @override
  String get engineAccountBalanceUnavailable => 'Can’t load your balance right now';

  @override
  String get engineAccountNoKeyNeeded => 'No API key needed when signed in';

  @override
  String get engineAccountUnsupported => 'This engine doesn’t support account sign-in';

  @override
  String get engineAccountSignInDeepSeek => 'Sign in with DeepSeek';

  @override
  String get engineAccountAutoStart => 'Signing in starts the engine automatically';

  @override
  String get engineAccountReplaceKey => 'Replace key';

  @override
  String get engineAccountClearKeyTitle => 'Clear API key?';

  @override
  String get engineAccountClearKeyBody =>
      'Removes the key saved in the app—and from the local engine too if it’s running.';

  @override
  String get engineAccountBrowserFailed => 'Couldn’t open the browser';

  @override
  String get engineAccountSignInSuccess => 'Signed in';

  @override
  String get engineAccountAlmostReady => 'Almost ready';

  @override
  String get engineAccountStartingEngine => 'Starting engine';

  @override
  String get engineAccountOpenSignInNext => 'The sign-in page opens next';

  @override
  String get engineAccountPreparingSignIn => 'Preparing sign-in';

  @override
  String get engineAccountOpenDeepSeekNext => 'Opening DeepSeek sign-in';

  @override
  String get engineAccountFinishInBrowser => 'Finish sign-in in your browser';

  @override
  String get engineAccountReturnToDsh => 'Return to DSH Pocket after signing in';

  @override
  String get engineAccountFinishingSignIn => 'Finishing sign-in';

  @override
  String get engineAccountSavingSignIn => 'Saving sign-in details';

  @override
  String get engineAccountAwaitingResult => 'Still waiting for sign-in';

  @override
  String get engineAccountCopySignInLink => 'Copy sign-in link';

  @override
  String get engineAccountReopenSignIn => 'Reopen sign-in';

  @override
  String get engineAccountCancelSignIn => 'Cancel sign-in';

  @override
  String get engineAccountSignInLinkCopied => 'Sign-in link copied';

  @override
  String get engineAccountSigningIn => 'Signing in';

  @override
  String get engineAccountSignedOut => 'Signed out';

  @override
  String get engineAccountUsageFact => 'Usage is charged to your account balance';

  @override
  String get engineAccountBrowserFact => 'Sign in with your browser. DSH never sees your password';

  @override
  String get engineAccountCredentialsFact => 'Sign-in credentials stay on this phone';

  @override
  String get engineSubagentTitle => 'Subagent';

  @override
  String get engineAgentLoopTitle => 'Agent loop';

  @override
  String get engineShellTitle => 'Command execution';

  @override
  String get engineSearchTitle => 'Web search';

  @override
  String get engineSearchNewApiBadge => 'New API';

  @override
  String get engineGeneralTitle => 'General';

  @override
  String get engineSettingsTitle => 'Engine parameters';

  @override
  String get engineSettingsReadFailed => 'Couldn’t load settings';

  @override
  String get engineSettingsRun => 'Runtime';

  @override
  String get engineSettingsPlugins => 'Plugins';

  @override
  String get engineSettingsPluginInventory => 'Plugin inventory';

  @override
  String get engineSettingsPluginStopped => 'Plugin isn’t running';

  @override
  String get engineSettingsEnablePlugin => 'Enable it to change its settings';

  @override
  String get engineSettingsNoEditableFields => 'No settings to change here';

  @override
  String get engineFieldRestoreDefault => 'Reset to default';

  @override
  String get engineFieldDecrease => 'Decrease';

  @override
  String get engineFieldIncrease => 'Increase';

  @override
  String get engineFieldRemove => 'Remove';

  @override
  String get engineFieldShow => 'Show';

  @override
  String get engineFieldFromEnvironment => 'Provided by the startup environment';

  @override
  String get engineFieldItem => 'item';

  @override
  String get engineFieldAlreadyAdded => 'Already added';

  @override
  String get engineFieldEnterName => 'Enter a name';

  @override
  String get engineFieldEnterNumber => 'Enter a number';

  @override
  String get engineFieldValue => 'Value';

  @override
  String get engineFieldNew => 'New';

  @override
  String get engineFieldRequired => 'Required';

  @override
  String get engineGeneralMissing => 'This host has no general settings';

  @override
  String get engineSettingsVersionRequired => 'Requires DSH 0.2.1 or later';

  @override
  String get engineGeneralWebDisplay => 'Web display';

  @override
  String get engineGeneralWebSending => 'Web sending';

  @override
  String get engineGeneralWebOnlyHint => 'Affects this host’s web app only, not native chat';

  @override
  String get engineGeneralData => 'Data';

  @override
  String get engineSubagentModelsTitle => 'Subagent models';

  @override
  String get engineChatLogTitle => 'Chat logs';

  @override
  String get engineThinkingTranslationTitle => 'Thinking translation';

  @override
  String get enginePluginIndexesTitle => 'Plugin market indexes';

  @override
  String get enginePermissionTitle => 'Permission';

  @override
  String get engineAgentPresetsTitle => 'Agent presets';

  @override
  String get engineDefaultModelTitle => 'Default model';

  @override
  String get engineWebAppearanceTitle => 'Web appearance';

  @override
  String get engineLanguageTitle => 'Language';

  @override
  String get engineFieldCommandTimeout => 'Command timeout';

  @override
  String get engineFieldMaxOutput => 'Output limit';

  @override
  String get engineFieldMaxTimeout => 'Max requested timeout';

  @override
  String get engineFieldMaxSpill => 'Spill file limit';

  @override
  String get engineFieldGracePeriod => 'Termination grace period';

  @override
  String get engineFieldDefaultCwd => 'Default working directory';

  @override
  String get engineFieldFollowChat => 'Follow chat';

  @override
  String get engineSubagentMaxDepth => 'Maximum recursion depth';

  @override
  String get engineFieldLayersUnit => 'levels';

  @override
  String get engineSubagentMaxActive => 'Max active subagents';

  @override
  String get engineFieldCountUnit => 'items';

  @override
  String get engineSubagentAllowModelChoice => 'Let AI choose subagent models';

  @override
  String get engineSubagentAllowedModels => 'Available models';

  @override
  String get engineAgentMaxParallelCalls => 'Parallel tool calls per step';

  @override
  String get engineFieldSearchProvider => 'Search service';

  @override
  String get engineFieldFetchProvider => 'Web fetch service';

  @override
  String get engineFieldBaseUrl => 'Service URL';

  @override
  String get engineSearchMaxUses => 'Max searches per request';

  @override
  String get engineFieldTimesUnit => 'times';

  @override
  String get engineSearchHelperModel => 'Helper model';

  @override
  String get engineFieldApiVersion => 'API version';

  @override
  String get engineFieldMaxTokens => 'Max output length';

  @override
  String get engineSearchResultsPerSearch => 'Results per search';

  @override
  String get engineFieldResultsUnit => 'results';

  @override
  String get engineSearchSendOriginalQuestion => 'Include your original question in searches';

  @override
  String get engineChatLogUpload => 'Upload chat logs to DeepSeek';

  @override
  String get engineTranslationProvider => 'Translation service';

  @override
  String get engineTranslationAccountPaid => 'DeepSeek account (paid)';

  @override
  String get engineTranslationApiPaid => 'DeepSeek API (paid)';

  @override
  String get engineTranslationTargetLanguage => 'Target language';

  @override
  String get engineTranslationFollowLanguage => 'Follow interface language';

  @override
  String get engineTranslationLanguageHint => 'Enter auto or a language code, such as zh, en or ja';

  @override
  String get enginePluginIndexSources => 'Index sources';

  @override
  String get enginePluginIndexUrl => 'Index URL';

  @override
  String get engineFieldHttpUrlHint => 'A URL starting with http:// or https://';

  @override
  String get enginePermissionNewChat => 'New chat permissions';

  @override
  String get engineAgentDefaultPreset => 'Default agent preset';

  @override
  String get engineProviderTitle => 'Provider';

  @override
  String get engineModelTitle => 'Model';

  @override
  String get engineFieldReasoningEffort => 'Thinking depth';

  @override
  String get engineGeneralShowCodingView => 'Show coding view';

  @override
  String get engineGeneralWorkDetails => 'Work details';

  @override
  String get engineFieldCompact => 'Compact';

  @override
  String get engineFieldStandard => 'Standard';

  @override
  String get engineFieldDetailed => 'Detailed';

  @override
  String get engineFieldVerbose => 'Verbose';

  @override
  String get engineGeneralCollapseTiming => 'When to collapse work details';

  @override
  String get engineGeneralOnCompletion => 'On completion';

  @override
  String get engineGeneralOnNewMessage => 'On new message';

  @override
  String get engineGeneralPerformanceUsage => 'Performance & usage';

  @override
  String get engineGeneralLinkOpening => 'Open links in';

  @override
  String get engineGeneralAppSidebar => 'App sidebar';

  @override
  String get engineGeneralDefaultBrowser => 'Default browser';

  @override
  String get engineGeneralBusySend => 'Send while AI is working';

  @override
  String get engineGeneralBusySendHint => 'Agent chats follow it too';

  @override
  String get engineGeneralQueueSend => 'Queue';

  @override
  String get engineGeneralSteerSend => 'Steer';

  @override
  String get engineFieldTheme => 'Theme';

  @override
  String get engineFieldFontSize => 'Text size';

  @override
  String get engineFieldCodeFontSize => 'Code font size';

  @override
  String get engineFieldTerminalFontSize => 'Terminal font size';

  @override
  String get engineFieldTextFont => 'Text font';

  @override
  String get engineFieldCodeFont => 'Code font';

  @override
  String get engineFieldTerminalFont => 'Terminal font';

  @override
  String get engineFieldInterfaceLanguage => 'Interface language';

  @override
  String get engineFieldSecondsUnit => 's';

  @override
  String get engineFieldBytesUnit => 'bytes';

  @override
  String get engineFieldGreaterThanZero => 'Greater than 0';

  @override
  String get engineFieldEnterNumeric => 'Enter a number';

  @override
  String get engineFieldEnterInteger => 'Enter a whole number';

  @override
  String get engineFieldInvalidFormat => 'Invalid format';

  @override
  String get engineFieldAddress => 'Address';

  @override
  String get engineFieldToken => 'Token';

  @override
  String get engineFieldService => 'Service';

  @override
  String get engineFieldTimeout => 'Timeout';

  @override
  String get engineFieldQuantity => 'Count';

  @override
  String get engineFieldMaxUses => 'Max uses';

  @override
  String get engineFieldMaxRetries => 'Max retries';

  @override
  String get engineFieldConcurrency => 'Concurrency';

  @override
  String get engineFieldInterval => 'Interval';

  @override
  String get engineFieldPrompt => 'Prompt';

  @override
  String get engineFieldSystemPrompt => 'System prompt';

  @override
  String get engineFieldTemperature => 'Temperature';

  @override
  String get engineFieldDebugMode => 'Debug mode';

  @override
  String get engineFieldVerboseLogs => 'Verbose logs';

  @override
  String get engineFieldPath => 'Path';

  @override
  String get engineFieldCwd => 'Working directory';

  @override
  String get engineFieldCommand => 'Command';

  @override
  String get engineFieldArguments => 'Arguments';

  @override
  String get engineFieldEnvironment => 'Environment variables';

  @override
  String get engineFieldHeaders => 'Headers';

  @override
  String get engineFieldProxy => 'Proxy';

  @override
  String get engineFieldAuto => 'Auto';

  @override
  String get engineFieldEnabled => 'Enabled';

  @override
  String get engineFieldOn => 'On';

  @override
  String get engineFieldOff => 'Off';

  @override
  String get engineFieldLow => 'Low';

  @override
  String get engineFieldMedium => 'Medium';

  @override
  String get engineFieldHigh => 'High';

  @override
  String get engineFieldMax => 'Max';

  @override
  String get engineFieldNone => 'None';

  @override
  String get engineFieldModified => 'Modified';

  @override
  String get engineFieldLocked => 'Fixed by config file';

  @override
  String get engineFieldSharedWithModel => 'Shared with models';

  @override
  String get engineFieldNotConfigured => 'Not configured';

  @override
  String get engineFieldConfigured => 'Configured';

  @override
  String get engineSettingsMissing => 'This host has no such setting';

  @override
  String get engineSettingsPluginDisabled => 'Required plugin isn’t enabled';

  @override
  String get engineSettingsReadOnly => 'Engine settings are read-only';

  @override
  String get engineSubagentSavedUnavailable => 'Saved but currently unavailable';

  @override
  String get engineSubagentKeepOneModel => 'Keep at least one model';

  @override
  String get engineSubagentLimits => 'Limits';

  @override
  String get engineSubagentModelSelection => 'Model selection';

  @override
  String get engineSubagentPickFirstModel => 'Choose a model to apply';

  @override
  String get engineSubagentReadModelsFailed => 'Couldn’t load models';

  @override
  String get engineSubagentNoModels => 'No models available yet';

  @override
  String get engineSubagentConnectModel => 'Add provider';

  @override
  String get engineSearchDeepSeek => 'DeepSeek search';

  @override
  String get engineSearchNewApi => 'New search API';

  @override
  String get engineProviderDeleteBody =>
      'Deletes this provider and its API key. Chats using it will need another model.';

  @override
  String get engineProviderReadFailed => 'Couldn’t load providers';

  @override
  String get engineProviderGone => 'This provider is gone';

  @override
  String get engineProviderProtocol => 'Protocol';

  @override
  String get engineProviderEnterKey => 'Enter API key';

  @override
  String get engineProviderIssues => 'Issues';

  @override
  String get engineProviderRejectedConfig => 'The engine rejected some settings';

  @override
  String get engineProviderConnection => 'Connection';

  @override
  String get engineProviderHeaders => 'Request headers (optional)';

  @override
  String get engineProviderHeadersWarning =>
      'Headers are saved in plain text and aren’t redacted from logs. Use API Key or a credential reference for secrets.';

  @override
  String get engineProviderHeaderName => 'Name';

  @override
  String get engineProviderHeaderValue => 'Value';

  @override
  String get engineProviderHeaderAdd => 'Add header';

  @override
  String get engineProviderHeaderInvalidName => 'Use letters, digits, or HTTP token symbols only—no spaces or colons';

  @override
  String get engineProviderHeaderReserved => 'User-Agent is set by the engine; remove this header';

  @override
  String get engineProviderHeaderLocked => 'Managed by the engine; the existing setting is preserved';

  @override
  String get engineProviderHeaderDuplicate => 'Header names must be unique (case-insensitive)';

  @override
  String get engineProviderHeaderInvalidValue =>
      'Single-line Latin-1 text only—no line breaks or control characters (except tabs)';

  @override
  String get engineProviderDefaultUrl => 'Default URL';

  @override
  String get engineProviderKeyNotRequired => 'Not needed';

  @override
  String get engineProviderNoModels => 'No models yet';

  @override
  String get engineProviderWebConfigured => 'Configured in Web—view or delete only here';

  @override
  String get engineProviderDelete => 'Delete provider';

  @override
  String get engineProviderConfigFile => 'Provided by the engine config file. Can’t delete it here';

  @override
  String get engineProviderTesting => 'Testing';

  @override
  String get engineProviderTestConnection => 'Test connection';

  @override
  String get engineProviderKeyFirst => 'Enter an API key first';

  @override
  String get engineProviderNoDiscoveredModels => 'The service listed no models. Add them manually.';

  @override
  String get engineProviderNeedModel => 'Add at least one model';

  @override
  String get engineProviderEdit => 'Edit provider';

  @override
  String get engineProviderAdd => 'Add provider';

  @override
  String get engineProviderBasicInfo => 'Basic info';

  @override
  String get engineProviderNameHint => 'e.g. My gateway';

  @override
  String get engineProviderCompatibleProtocol => 'Compatible protocol';

  @override
  String get engineProviderKeepStoredKey => 'Saved. Leave blank to keep it';

  @override
  String get engineProviderSaving => 'Saving';

  @override
  String get engineProviderWaitingEngine => 'Waiting for engine';

  @override
  String get engineProviderFetchingModels => 'Fetching models';

  @override
  String get engineProviderFetchModels => 'Fetch models';

  @override
  String get engineProviderAddManually => 'Add manually';

  @override
  String get engineProviderManualModel => 'Add model manually';

  @override
  String get engineProviderModelId => 'Model ID';

  @override
  String get engineProviderSelectModels => 'Select models';

  @override
  String get engineProviderSearchModels => 'Search models';

  @override
  String get engineProviderDeselectAll => 'Deselect all';

  @override
  String get engineProviderSelectAll => 'Select all';

  @override
  String get engineProviderNoMatchingModels => 'No matching models';

  @override
  String get engineProviderAlreadyAdded => 'Added';

  @override
  String get engineProviderReady => 'Ready';

  @override
  String get engineProviderMissingKey => 'Missing API key';

  @override
  String get engineProviderMisconfigured => 'Invalid config';

  @override
  String get engineProviderInactive => 'Not enabled';

  @override
  String get engineProviderConfiguredInWeb => 'Configured in Web';

  @override
  String get engineProvidersTitle => 'Models';

  @override
  String get engineProvidersNotConnected => 'Not connected to the engine';

  @override
  String get engineProvidersStartEngine => 'Start the engine to add providers';

  @override
  String get engineProvidersUnsupported => 'Custom providers aren’t available right now';

  @override
  String get engineProvidersUnavailableBody =>
      'The host isn’t offering custom provider settings. Usually the model plugin didn’t start, for example because an imported model setting is invalid. It can also mean the host’s DSH is older than 0.2.1. Check the Plugins page for a plugin that failed to load, or restart the engine and try again.';

  @override
  String get engineProvidersNotConfiguredHere => 'Not configured on this host';

  @override
  String get engineProvidersSigningIn => 'Signing in…';

  @override
  String get engineProvidersSignInOrKey => 'Sign in or enter an API key';

  @override
  String get engineProvidersOfficial => 'Official';

  @override
  String get engineProvidersChatGptOfficial => 'Official ChatGPT subscription';

  @override
  String get engineSubscriptionReconnectAccount => 'Sign in to previous account';

  @override
  String get engineSubscriptionUseAnotherAccount => 'Use another account';

  @override
  String get engineSubscriptionPlanNotEnabled => 'This grant does not allow ChatGPT subscription models.';

  @override
  String get engineSubscriptionRevocationUnconfirmed =>
      'Signed out locally, but couldn’t confirm revocation with OpenAI.';

  @override
  String get engineProvidersSubscription => 'Subscriptions';

  @override
  String get engineProvidersCustom => 'Custom';

  @override
  String get engineProvidersCompatibleHint => 'OpenAI- and Anthropic-compatible services';

  @override
  String get engineProvidersReadOnly => 'Engine settings are read-only. Can’t add providers';

  @override
  String get engineSubscriptionSignOutBody => 'Its models will be removed from the model picker.';

  @override
  String get engineSubscriptionNoModels => 'No models';

  @override
  String get engineSubscriptionModelsFailed => 'Couldn’t load models';

  @override
  String get engineSubscriptionPreparing => 'Preparing…';

  @override
  String get engineSubscriptionCancelled => 'Sign-in cancelled';

  @override
  String get engineSubscriptionIncomplete => 'Sign-in incomplete';

  @override
  String get engineSubscriptionWaitingSignIn => 'Waiting for sign-in…';

  @override
  String get engineSubscriptionReopen => 'Reopen';

  @override
  String get engineSubscriptionCode => 'Verification code';

  @override
  String get engineSubscriptionWaitingVerification => 'Waiting for verification…';

  @override
  String get engineSubscriptionCopyCode => 'Copy code';

  @override
  String get engineSubscriptionOpenVerification => 'Open verification';

  @override
  String get engineSubscriptionPasteRedirect => 'Paste the redirected URL';

  @override
  String get engineSubscriptionPasteCode => 'Paste the authorization code';

  @override
  String get engineSubscriptionPasteHere => 'Paste here';

  @override
  String get engineSubscriptionConfirm => 'Confirm';

  @override
  String get engineSubscriptionTryAgain => 'Try again';

  @override
  String engineAccountWelcome(String name) {
    return 'Welcome, $name';
  }

  @override
  String engineLayerCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count levels', one: '1 level');
    return '$_temp0';
  }

  @override
  String engineFieldDefaultValue(String value) {
    return 'Default $value';
  }

  @override
  String engineFieldDefaultValueUnit(String value, String unit) {
    return 'Default $value $unit';
  }

  @override
  String engineFieldCurrentValue(String value) {
    return 'Current $value';
  }

  @override
  String engineFieldRemoveItem(String name) {
    return 'Remove $name';
  }

  @override
  String engineFieldAddItem(String item) {
    return 'Add $item';
  }

  @override
  String engineFieldItemIndex(int index) {
    return 'Item $index';
  }

  @override
  String engineFieldByteCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count bytes', one: '1 byte');
    return '$_temp0';
  }

  @override
  String engineFieldHours(String value) {
    return '$value h';
  }

  @override
  String engineFieldMinutes(String value) {
    return '$value min';
  }

  @override
  String engineFieldSeconds(String value) {
    return '$value s';
  }

  @override
  String engineFieldMilliseconds(String value) {
    return '$value ms';
  }

  @override
  String engineFieldPositiveMax(String max) {
    return 'Greater than 0, up to $max';
  }

  @override
  String engineFieldMin(String min) {
    return 'At least $min';
  }

  @override
  String engineFieldMaxBound(String max) {
    return 'At most $max';
  }

  @override
  String engineFieldBelowMin(String min) {
    return 'Must be at least $min';
  }

  @override
  String engineFieldAboveMax(String max) {
    return 'Must be at most $max';
  }

  @override
  String engineFieldMultiple(String step) {
    return 'Must be a multiple of $step';
  }

  @override
  String engineFieldMinCharacters(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'At least $count characters',
      one: 'At least 1 character',
    );
    return '$_temp0';
  }

  @override
  String engineFieldMaxCharacters(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'At most $count characters',
      one: 'At most 1 character',
    );
    return '$_temp0';
  }

  @override
  String engineSubagentUnavailableProvider(String provider) {
    return '$provider · Currently unavailable';
  }

  @override
  String engineProviderDeleteTitle(String name) {
    return 'Delete “$name”?';
  }

  @override
  String engineProviderDeleteFailed(String error) {
    return 'Couldn’t delete: $error';
  }

  @override
  String engineProviderModelCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Models · $count', one: 'Model · 1');
    return '$_temp0';
  }

  @override
  String engineProviderContext(String size) {
    return 'Context $size';
  }

  @override
  String engineProviderTestPassed(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Connected · Listed $count models',
      one: 'Connected · Listed 1 model',
    );
    return '$_temp0';
  }

  @override
  String engineProviderCompletedUrl(String url) {
    return 'Completed as $url';
  }

  @override
  String engineProviderSaveFailed(String error) {
    return 'Couldn’t save: $error';
  }

  @override
  String engineProviderCandidateCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count total', one: '1 total');
    return '$_temp0';
  }

  @override
  String engineProviderAddModels(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Add $count models', one: 'Add 1 model');
    return '$_temp0';
  }

  @override
  String engineProviderModels(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count models', one: '1 model');
    return '$_temp0';
  }

  @override
  String engineProvidersSummary(int total, int ready) {
    String _temp0 = intl.Intl.pluralLogic(total, locale: localeName, other: '$total providers', one: '1 provider');
    return '$_temp0 · $ready ready';
  }

  @override
  String engineProvidersAccount(String name) {
    return 'Account · $name';
  }

  @override
  String engineProvidersSignedInAccount(String account) {
    return 'Signed in · $account';
  }

  @override
  String engineSubscriptionSignIn(String provider) {
    return 'Sign in to $provider';
  }

  @override
  String engineSubscriptionSignOutTitle(String provider) {
    return 'Sign out of $provider?';
  }

  @override
  String engineSubscriptionSignOutFailed(String error) {
    return 'Couldn’t sign out: $error';
  }

  @override
  String engineSubscriptionCodeSemantics(String code) {
    return 'Verification code $code';
  }

  @override
  String engineFieldItemCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count items', one: '1 item');
    return '$_temp0';
  }

  @override
  String engineFieldUseCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count times', one: '1 time');
    return '$_temp0';
  }

  @override
  String engineFieldResultCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count results', one: '1 result');
    return '$_temp0';
  }

  @override
  String engineFieldMinCharactersDecimal(String bound) {
    return 'At least $bound characters';
  }

  @override
  String engineFieldMaxCharactersDecimal(String bound) {
    return 'At most $bound characters';
  }

  @override
  String engineLayerValue(String value) {
    return '$value levels';
  }

  @override
  String engineFieldEnterPositiveRange(String max) {
    return 'Enter a number above 0, up to $max';
  }

  @override
  String engineFieldEnterBoundedRange(String min, String max) {
    return 'Enter a number from $min to $max';
  }

  @override
  String get engineModelTokenLimits => 'Token limits';

  @override
  String get engineModelContextLength => 'Context length';

  @override
  String get engineModelContextOverrideHint =>
      'Leave blank for the catalog default. Increasing it raises the limit for context usage and compaction.';

  @override
  String get engineModelMaxOutput => 'Max output';

  @override
  String engineModelDefaultSize(String size) {
    return 'Default $size';
  }

  @override
  String get engineModelCapabilities => 'Capabilities';

  @override
  String get engineModelInputType => 'Input';

  @override
  String get engineModelInputText => 'Text';

  @override
  String get engineModelInputTextImage => 'Text + image';

  @override
  String get engineModelThinking => 'Thinking';

  @override
  String get engineModelVision => 'Vision';

  @override
  String get engineModelLevels => 'Available levels';

  @override
  String get engineModelNeedLevel => 'Pick at least one level';

  @override
  String get engineFieldEditOnWeb => 'Edit this item on the web';

  @override
  String get engineSettingsHostChanged => 'The host changed. Reopen these settings to edit.';

  @override
  String get engineSecretTargetChanged => 'This field changed. Reopen it to edit.';

  @override
  String engineSettingsGroupCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count settings', one: '1 setting');
    return '$_temp0';
  }

  @override
  String get engineGeneralFoldedReplies => 'Replies after collapse';

  @override
  String get engineGeneralFoldedAll => 'All replies';

  @override
  String get engineGeneralFoldedFinal => 'Final answer only';

  @override
  String get engineGeneralParallelUploads => 'Files uploaded at once';

  @override
  String get enginePersonaTitle => 'Persona';

  @override
  String get enginePersonaPrefix => 'Persona prefix';

  @override
  String get enginePersonaSuffix => 'Persona suffix';

  @override
  String get enginePersonaFooter =>
      'Added at the very start and end of the system prompt, from the next turn. Double braces reference a variable; a misspelt one fails the turn.';

  @override
  String get engineActionCards => 'Personalized recommendations';

  @override
  String get engineActionCardsHint => 'Cards below answers';

  @override
  String get featuresCordisSubtitle => 'Dynamic plugins · Cleared when the engine restarts';

  @override
  String get featuresCordisUnavailable => 'Cordis isn’t available here';

  @override
  String get featuresCordisRemoteUnavailable => 'Unavailable over DSH Remote';

  @override
  String get featuresCordisReadFailed => 'Couldn’t load plugins';

  @override
  String get featuresCordisEmpty => 'No dynamic plugins yet';

  @override
  String get featuresCordisEmptyHint => 'Plugins appear here once created';

  @override
  String get featuresCurrentChat => 'Current chat';

  @override
  String get featuresOtherChats => 'Other chats';

  @override
  String featuresPresetDefaultSet(String name) {
    return 'New chats will use “$name”';
  }

  @override
  String get featuresPresetDefaultFailed => 'Couldn’t set as default';

  @override
  String featuresPresetDeleteTitle(String name) {
    return 'Delete “$name”?';
  }

  @override
  String get featuresPresetDeleteHint => 'It won’t be available for new chats. Existing chats stay as they are.';

  @override
  String get featuresDeleted => 'Deleted';

  @override
  String get featuresDeleteFailed => 'Couldn’t delete';

  @override
  String get featuresPresetAlreadyDefault => 'Default for new chats';

  @override
  String get featuresPresetSetDefault => 'Use for new chats';

  @override
  String get featuresPresetViewConfig => 'View configuration';

  @override
  String get featuresPresetDuplicate => 'Duplicate preset';

  @override
  String get featuresPresetDefaultDeleteHint => 'Set another preset as the default for new chats first';

  @override
  String get featuresAgentPresets => 'Agent presets';

  @override
  String get featuresAgentPresetsSubtitle => 'Tools and behavior for new chats';

  @override
  String get featuresNew => 'New';

  @override
  String get featuresPresetsReadFailed => 'Couldn’t load agent presets';

  @override
  String get featuresLoadFailed => 'Couldn’t load';

  @override
  String get featuresNewChatDefault => 'Default for new chats';

  @override
  String get featuresEmptyDocument => '(Empty)';

  @override
  String get featuresReadFailed => 'Couldn’t read';

  @override
  String featuresTodayTime(String time) {
    return 'Today $time';
  }

  @override
  String featuresTomorrowTime(String time) {
    return 'Tomorrow $time';
  }

  @override
  String featuresYesterdayTime(String time) {
    return 'Yesterday $time';
  }

  @override
  String featuresScheduleSummaryNext(String rule, String time) {
    return '$rule · Next $time';
  }

  @override
  String get featuresEnded => 'Ended';

  @override
  String featuresScheduleSummaryEnded(String time) {
    return 'Ended · Ran $time';
  }

  @override
  String featuresJobElapsed(String span) {
    return 'Running for $span';
  }

  @override
  String featuresJobDuration(String span) {
    return 'Took $span';
  }

  @override
  String get featuresPermissionReadOnly => 'Read only';

  @override
  String get featuresPermissionWorkspaceWrite => 'Workspace write';

  @override
  String get featuresPermissionFullAccess => 'Full access';

  @override
  String get featuresPermissionAutoReview => 'Auto review';

  @override
  String get featuresPermissionCustom => 'Custom';

  @override
  String get featuresPermissionReadOnlyHint => 'View files without changing them';

  @override
  String get featuresPermissionWorkspaceWriteHint => 'Edit workspace files; ask before going beyond';

  @override
  String get featuresPermissionFullAccessHint => 'Run without asking';

  @override
  String get featuresPermissionAutoReviewHint => 'The model reviews each action and asks when unsure';

  @override
  String get featuresPresetStandard => 'Standard mode';

  @override
  String get featuresPresetChat => 'Chat mode';

  @override
  String get featuresPresetPtc => 'PTC mode';

  @override
  String get featuresPresetMinimal => 'Minimal mode';

  @override
  String get featuresPresetCreator => 'Creator mode';

  @override
  String get featuresPresetStandardDescription => 'Code, files, and research for most tasks';

  @override
  String get featuresPresetChatDescription =>
      'Conversation close to DeepSeek on the web: searches and reads links as needed, never touches files or commands';

  @override
  String get featuresPresetPtcDescription => 'Batch tool calls, then filter, analyze, and summarize';

  @override
  String get featuresPresetMinimalDescription => 'Terminal and image viewing only, for testing and comparison';

  @override
  String get featuresPresetCreatorDescription => 'Have the agent write plugins to customize DSH';

  @override
  String featuresHostUnreachable(String name) {
    return 'Can’t connect to “$name”';
  }

  @override
  String featuresHostConnecting(String name) {
    return 'Connecting to “$name”…';
  }

  @override
  String get featuresJobs => 'Background jobs';

  @override
  String get featuresJobsSubtitle => 'Cleared when the engine restarts';

  @override
  String get featuresJobsReadFailed => 'Couldn’t load background jobs';

  @override
  String get featuresJobsEmpty => 'No background jobs';

  @override
  String get featuresJobsEmptyHint => 'Commands such as dev servers appear here';

  @override
  String featuresJobsEndedCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Ended · $count', one: 'Ended · 1');
    return '$_temp0';
  }

  @override
  String get featuresJobStopTitle => 'Stop this job?';

  @override
  String get featuresJobAlreadyEnded => 'This job has already ended';

  @override
  String get featuresJobStopFailed => 'Couldn’t stop';

  @override
  String get featuresJobOutput => 'Job output';

  @override
  String get featuresOutput => 'Output';

  @override
  String featuresJobRecentLines(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Last $count lines', one: 'Last 1 line');
    return '$_temp0';
  }

  @override
  String get featuresJobOutputSubject => 'DSH job output';

  @override
  String get featuresJobOutputReadFailed => 'Couldn’t read output';

  @override
  String get featuresJobOutputWaiting => 'Waiting for output…';

  @override
  String get featuresJobOutputEmpty => 'No output';

  @override
  String get featuresPermissionAutoTitle => 'Turn on Auto review?';

  @override
  String get featuresPermissionAutoWarning => 'The model decides whether to allow each action. It may get it wrong.';

  @override
  String get featuresSwitchFailed => 'Couldn’t switch';

  @override
  String get featuresPermissions => 'Permissions';

  @override
  String get featuresPermissionsSubtitle => 'Choose when to ask before running commands or editing files';

  @override
  String get featuresPermissionsReadFailed => 'Couldn’t load permissions';

  @override
  String get featuresPermissionCustomHint => 'Choosing a preset replaces your custom permissions';

  @override
  String get featuresModuleInstructions => 'Workspace instructions';

  @override
  String get featuresModuleTime => 'Time awareness';

  @override
  String get featuresModuleBash => 'Bash command tool';

  @override
  String get featuresModulePersistentBash => 'Persistent Bash tool';

  @override
  String get featuresModulePowerShell => 'PowerShell command tool';

  @override
  String get featuresModuleFiles => 'File read/write tool';

  @override
  String get featuresModuleFileSearch => 'File search tool';

  @override
  String get featuresModuleJobs => 'Background job tool';

  @override
  String get featuresModuleSchedule => 'Automation tool';

  @override
  String get featuresModuleLocalSkills => 'Local skill loading';

  @override
  String get featuresModuleSkillTool => 'Skill loading tool';

  @override
  String get featuresModuleGoalCommand => 'Goal management command';

  @override
  String get featuresModuleGoalTool => 'Goal management tool';

  @override
  String get featuresModulePlan => 'Plan mode';

  @override
  String get featuresModuleCompaction => 'Context compaction';

  @override
  String get featuresModuleCompactCommand => 'Context compaction command';

  @override
  String get featuresModuleAskUser => 'Ask user tool';

  @override
  String get featuresModuleTodo => 'Todo list tool';

  @override
  String get featuresModuleWeb => 'Web search and fetch tool';

  @override
  String get featuresModulePresent => 'File delivery tool';

  @override
  String get featuresModuleCordis => 'Plugin API lookup tool';

  @override
  String get featuresModuleSubagent => 'Subagent delegation tool';

  @override
  String get featuresModuleSubagentControl => 'Subagent control tool';

  @override
  String get featuresModuleWorkflow => 'Workflow tool';

  @override
  String get featuresModulePluginManager => 'Plugin management tool';

  @override
  String get featuresModulePluginMarket => 'Plugin marketplace tool';

  @override
  String get featuresModuleToolCalls => 'Tool call style';

  @override
  String get featuresModuleTerminal => 'Persistent terminal service';

  @override
  String get featuresModulePersona => 'Agent persona';

  @override
  String get featuresGroupDelegation => 'Subagent delegation';

  @override
  String get featuresGroupTerminal => 'Persistent terminal';

  @override
  String get featuresPresetIdRequired => 'Enter an ID';

  @override
  String get featuresPresetIdLength => 'Up to 40 characters';

  @override
  String get featuresPresetIdFormat => 'Use lowercase letters, numbers, and hyphens';

  @override
  String get featuresPresetIdTaken => 'This ID is already in use';

  @override
  String featuresPresetCopyName(String name) {
    return '$name copy';
  }

  @override
  String get featuresPresetBasedOn => 'Based on';

  @override
  String get featuresNameRequired => 'Enter a name';

  @override
  String get featuresCreatorOpenFailed => 'Couldn’t open Creator mode';

  @override
  String get featuresPresetNameHint => 'For example: Code review';

  @override
  String get featuresPresetId => 'ID';

  @override
  String get featuresPresetIdHint => 'Lowercase letters, numbers, and hyphens';

  @override
  String get featuresPresetDescription => 'Description';

  @override
  String get featuresPresetDescriptionHint => 'Describe what it’s for in one sentence';

  @override
  String get featuresPresetConfigReadFailed => 'Couldn’t load preset configuration';

  @override
  String get featuresPresetCreateTitle => 'New agent preset';

  @override
  String get featuresPresetDuplicateTitle => 'Duplicate agent preset';

  @override
  String get featuresPresetEditTitle => 'Edit agent preset';

  @override
  String get featuresCreatorOpening => 'Opening Creator mode';

  @override
  String get featuresWaitingEngine => 'Waiting for the engine';

  @override
  String get featuresCreatorUnavailable => 'Creator mode unavailable';

  @override
  String get featuresPresetStartUpdate => 'Start updating';

  @override
  String get featuresPresetStartCreate => 'Start creating';

  @override
  String get featuresPresetSystemPrompt => 'System prompt';

  @override
  String get featuresPresetSystemPromptHint => 'Who you are and how you work';

  @override
  String get featuresPresetReplaceSystemPrompt => 'Replace the full system prompt';

  @override
  String get featuresPresetTools => 'Tools';

  @override
  String get featuresSkills => 'Skills';

  @override
  String get featuresPresetContextModes => 'Context and modes';

  @override
  String get featuresCronMinute => 'Minutes';

  @override
  String get featuresCronHour => 'Hours';

  @override
  String get featuresDate => 'Date';

  @override
  String get featuresCronMonth => 'Month';

  @override
  String get featuresCronWeekday => 'Day of week';

  @override
  String get featuresCronRequired => 'Enter a 5-field Cron expression';

  @override
  String get featuresCronWhitespace => 'No leading or trailing spaces';

  @override
  String featuresCronFieldCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Expected 5 fields, got $count',
      one: 'Expected 5 fields, got 1',
    );
    return '$_temp0';
  }

  @override
  String featuresCronInvalidField(int index, String name) {
    return 'Field $index ($name) is invalid';
  }

  @override
  String get featuresWeekdayMon => 'Mon';

  @override
  String get featuresWeekdayTue => 'Tue';

  @override
  String get featuresWeekdayWed => 'Wed';

  @override
  String get featuresWeekdayThu => 'Thu';

  @override
  String get featuresWeekdayFri => 'Fri';

  @override
  String get featuresWeekdaySat => 'Sat';

  @override
  String get featuresWeekdaySun => 'Sun';

  @override
  String get featuresMonthJan => 'January';

  @override
  String get featuresMonthFeb => 'February';

  @override
  String get featuresMonthMar => 'March';

  @override
  String get featuresMonthApr => 'April';

  @override
  String get featuresMonthMay => 'May';

  @override
  String get featuresMonthJun => 'June';

  @override
  String get featuresMonthJul => 'July';

  @override
  String get featuresMonthAug => 'August';

  @override
  String get featuresMonthSep => 'September';

  @override
  String get featuresMonthOct => 'October';

  @override
  String get featuresMonthNov => 'November';

  @override
  String get featuresMonthDec => 'December';

  @override
  String featuresWeekdayName(String day) {
    return '$day';
  }

  @override
  String featuresCronWeekdayRange(String first, String last) {
    return '$first–$last';
  }

  @override
  String featuresCronEveryDay(String months) {
    return 'Every day$months';
  }

  @override
  String featuresCronMonthDays(String days, String months) {
    return 'Monthly on $days$months';
  }

  @override
  String featuresCronMonthDaysAndWeekdays(String days, String weekdays, String months) {
    return 'Monthly on $days, if $weekdays$months';
  }

  @override
  String featuresCronMonthDaysOrWeekdays(String days, String weekdays, String months) {
    return 'Monthly on $days or $weekdays$months';
  }

  @override
  String featuresCronHourRange(String first, String last) {
    return '$first to $last';
  }

  @override
  String get featuresEveryMinute => 'Every minute';

  @override
  String featuresCronEveryMinutes(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Every $count minutes',
      one: 'Every minute',
    );
    return '$_temp0';
  }

  @override
  String get featuresEveryHour => 'Every hour';

  @override
  String featuresCronHourlyMinutes(String minutes) {
    return 'At minute $minutes of every hour';
  }

  @override
  String featuresCronHoursEveryMinute(String hours) {
    return 'Every minute during hour $hours';
  }

  @override
  String featuresCronHoursEveryMinutes(String hours, int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Every $count minutes during hour $hours',
      one: 'Every minute during hour $hours',
    );
    return '$_temp0';
  }

  @override
  String featuresCronEveryHours(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Every $count hours', one: 'Every hour');
    return '$_temp0';
  }

  @override
  String featuresCronHoursMinutes(String hours, String minutes) {
    return 'At minute $minutes during hour $hours';
  }

  @override
  String get featuresRepeatDaily => 'Daily';

  @override
  String get featuresRepeatWeekdays => 'Weekdays';

  @override
  String get featuresRepeatWeekly => 'Weekly';

  @override
  String get featuresRepeatMonthly => 'Monthly';

  @override
  String get featuresRepeatInterval => 'Interval';

  @override
  String get featuresRepeatOnce => 'Once';

  @override
  String get featuresRepeatAdvanced => 'Advanced';

  @override
  String get featuresRepeatCustom => 'Custom';

  @override
  String get featuresIntervalSeconds => 'Seconds';

  @override
  String get featuresZoneUnavailable => 'Time zone unavailable';

  @override
  String get featuresChooseDay => 'Choose at least one day';

  @override
  String get featuresIntervalMinimum => 'Interval must be at least 1';

  @override
  String get featuresMinimumMinute => 'At least 1 minute';

  @override
  String get featuresTimeDoesNotExist => 'This time doesn’t exist in this time zone';

  @override
  String get featuresChooseFutureTime => 'Choose a future time';

  @override
  String get featuresCronNeverRuns => 'This expression never runs';

  @override
  String featuresRuleDaily(String time) {
    return 'Daily at $time';
  }

  @override
  String featuresRuleWeekdays(String time) {
    return 'Weekdays at $time';
  }

  @override
  String featuresRuleWeekends(String time) {
    return 'Weekends at $time';
  }

  @override
  String featuresRuleWeekly(String days, String time) {
    return 'Every $days at $time';
  }

  @override
  String featuresRuleMonthly(String days, String time) {
    return 'Monthly on $days at $time';
  }

  @override
  String get featuresRepeat => 'Repeat';

  @override
  String get featuresChat => 'Chat';

  @override
  String get featuresWorkspace => 'Workspace';

  @override
  String get featuresInstructionRequired => 'Enter instructions';

  @override
  String featuresScheduleSaveError(String reason) {
    return 'Couldn’t save: $reason';
  }

  @override
  String featuresScheduleCreateError(String reason) {
    return 'Couldn’t create: $reason';
  }

  @override
  String get featuresScheduleNameHint => 'For example: Daily standup reminder';

  @override
  String get featuresScheduleInstruction => 'Instructions';

  @override
  String get featuresScheduleInstructionHint => 'For example: Summarize yesterday’s commits for me';

  @override
  String get featuresScheduleRunTime => 'Run time';

  @override
  String get featuresScheduleOpenChat => 'View chat';

  @override
  String get featuresScheduleEditTitle => 'Edit automation';

  @override
  String get featuresScheduleCreateTitle => 'New automation';

  @override
  String get featuresScheduleSaving => 'Saving';

  @override
  String get featuresScheduleCreating => 'Creating in chat';

  @override
  String get featuresTime => 'Time';

  @override
  String get featuresNotSelected => 'Not selected';

  @override
  String featuresMonthDaysLabel(String days) {
    return 'Day $days';
  }

  @override
  String get featuresTimeZone => 'Time zone';

  @override
  String get featuresScheduleRunLocation => 'Run in';

  @override
  String get featuresJustCreatedChat => 'Just-created chat';

  @override
  String get featuresModel => 'Model';

  @override
  String get featuresRequestRefused => 'The engine didn’t accept this request';

  @override
  String get featuresScheduleNotFound => 'This automation no longer exists';

  @override
  String get featuresScheduleEndedError => 'This automation has ended and can’t be edited';

  @override
  String get featuresScheduleConflict => 'This automation just changed. Go back and try again.';

  @override
  String get featuresScheduleInvalidPrompt => 'Enter a name and instructions. Names can have up to 120 characters.';

  @override
  String get featuresScheduleInvalidTime => 'Invalid run time';

  @override
  String get featuresScheduleIntervalTooShort => 'Interval must be at least 1 minute';

  @override
  String get featuresScheduleTimeOutOfRange => 'Time is out of range';

  @override
  String get featuresScheduleSubagentError => 'This chat can’t receive automations';

  @override
  String get featuresEvery => 'Every';

  @override
  String get featuresCronExpression => 'Cron expression';

  @override
  String get featuresCronFieldGuide => 'Min  Hour  Day  Month  Weekday';

  @override
  String featuresZoneTimeSuffix(String city) {
    return ' ($city time)';
  }

  @override
  String get featuresScheduleNextLocal => 'Next runs (this phone’s time)';

  @override
  String get featuresScheduleNext => 'Next runs';

  @override
  String featuresMonthDayChoice(int day) {
    return 'Day $day';
  }

  @override
  String get featuresZonesCommon => 'Common';

  @override
  String get featuresZonesAll => 'All';

  @override
  String get featuresZoneSearchHint => 'Search cities, time zones, or UTC offsets';

  @override
  String get featuresZonesNoMatch => 'No matching time zones';

  @override
  String get featuresZoneUTC => 'Coordinated Universal Time';

  @override
  String get featuresZoneShanghai => 'Shanghai';

  @override
  String get featuresZoneUrumqi => 'Urumqi';

  @override
  String get featuresZoneHongKong => 'Hong Kong';

  @override
  String get featuresZoneMacau => 'Macau';

  @override
  String get featuresZoneTaipei => 'Taipei';

  @override
  String get featuresZoneTokyo => 'Tokyo';

  @override
  String get featuresZoneSeoul => 'Seoul';

  @override
  String get featuresZoneSingapore => 'Singapore';

  @override
  String get featuresZoneKualaLumpur => 'Kuala Lumpur';

  @override
  String get featuresZoneBangkok => 'Bangkok';

  @override
  String get featuresZoneHoChiMinh => 'Ho Chi Minh City';

  @override
  String get featuresZoneJakarta => 'Jakarta';

  @override
  String get featuresZoneManila => 'Manila';

  @override
  String get featuresZoneKolkata => 'Kolkata';

  @override
  String get featuresZoneDubai => 'Dubai';

  @override
  String get featuresZoneJerusalem => 'Jerusalem';

  @override
  String get featuresZoneLondon => 'London';

  @override
  String get featuresZoneDublin => 'Dublin';

  @override
  String get featuresZoneLisbon => 'Lisbon';

  @override
  String get featuresZoneParis => 'Paris';

  @override
  String get featuresZoneBerlin => 'Berlin';

  @override
  String get featuresZoneMadrid => 'Madrid';

  @override
  String get featuresZoneRome => 'Rome';

  @override
  String get featuresZoneAmsterdam => 'Amsterdam';

  @override
  String get featuresZoneZurich => 'Zurich';

  @override
  String get featuresZoneStockholm => 'Stockholm';

  @override
  String get featuresZoneWarsaw => 'Warsaw';

  @override
  String get featuresZoneAthens => 'Athens';

  @override
  String get featuresZoneIstanbul => 'Istanbul';

  @override
  String get featuresZoneMoscow => 'Moscow';

  @override
  String get featuresZoneCairo => 'Cairo';

  @override
  String get featuresZoneJohannesburg => 'Johannesburg';

  @override
  String get featuresZoneLagos => 'Lagos';

  @override
  String get featuresZoneNewYork => 'New York';

  @override
  String get featuresZoneToronto => 'Toronto';

  @override
  String get featuresZoneChicago => 'Chicago';

  @override
  String get featuresZoneDenver => 'Denver';

  @override
  String get featuresZonePhoenix => 'Phoenix';

  @override
  String get featuresZoneLosAngeles => 'Los Angeles';

  @override
  String get featuresZoneVancouver => 'Vancouver';

  @override
  String get featuresZoneAnchorage => 'Anchorage';

  @override
  String get featuresZoneMexicoCity => 'Mexico City';

  @override
  String get featuresZoneBogota => 'Bogota';

  @override
  String get featuresZoneLima => 'Lima';

  @override
  String get featuresZoneSantiago => 'Santiago';

  @override
  String get featuresZoneSaoPaulo => 'Sao Paulo';

  @override
  String get featuresZoneBuenosAires => 'Buenos Aires';

  @override
  String get featuresZoneHonolulu => 'Honolulu';

  @override
  String get featuresZoneAuckland => 'Auckland';

  @override
  String get featuresZoneSydney => 'Sydney';

  @override
  String get featuresZoneMelbourne => 'Melbourne';

  @override
  String get featuresZoneBrisbane => 'Brisbane';

  @override
  String get featuresZonePerth => 'Perth';

  @override
  String get featuresScheduleCreated => 'Created';

  @override
  String get featuresSchedulesReadFailed => 'Couldn’t load automations';

  @override
  String get featuresSchedulesEmpty => 'No automations yet';

  @override
  String get featuresSchedulesEmptyHint => 'Send to a chat and run automatically at the scheduled time';

  @override
  String get featuresScheduleNewTask => 'New automation';

  @override
  String get featuresSchedulesNoMatch => 'No matching automations';

  @override
  String get featuresSchedulesNoActive => 'No active automations';

  @override
  String get featuresSchedulesNoEnded => 'No ended automations';

  @override
  String get featuresSchedules => 'Automations';

  @override
  String get featuresSchedulesSubtitle => 'Send to the original chat at the scheduled time';

  @override
  String get featuresSchedulesSearch => 'Search automations';

  @override
  String featuresSchedulesAllCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'All $count', one: 'All 1');
    return '$_temp0';
  }

  @override
  String get featuresScheduleUntitled => 'Untitled automation';

  @override
  String get featuresScheduleSent => 'Sent to chat';

  @override
  String get featuresView => 'View';

  @override
  String get featuresSendFailed => 'Couldn’t send';

  @override
  String get featuresScheduleDeleteTitle => 'Delete this automation?';

  @override
  String get featuresScheduleDeleteHint =>
      'Future runs will stop and run history will be deleted. The original chat stays as it is.';

  @override
  String get featuresScheduleDeleted => 'Automation deleted';

  @override
  String get featuresScheduleActive => 'Active';

  @override
  String get featuresScheduleRun => 'Run';

  @override
  String get featuresScheduleNextRun => 'Next';

  @override
  String get featuresScheduleLastRun => 'Last';

  @override
  String get featuresScheduleRule => 'Rule';

  @override
  String get featuresScheduleLinkedChat => 'Linked chat';

  @override
  String get featuresScheduleChatDeleted => 'Chat deleted';

  @override
  String get featuresScheduleEdit => 'Edit automation';

  @override
  String get featuresScheduleRunNow => 'Run now';

  @override
  String get featuresScheduleHistory => 'Run history';

  @override
  String get featuresScheduleNeverRun => 'No runs yet';

  @override
  String get featuresScheduleHistoryUnavailable => 'History unavailable';

  @override
  String get featuresScheduleHistoryReadFailed => 'Couldn’t load run history';

  @override
  String get featuresScheduleDelete => 'Delete automation';

  @override
  String featuresExportSavedTo(String path) {
    return 'Saved to $path';
  }

  @override
  String get featuresExportTitle => 'Export chat logs';

  @override
  String get featuresExportSubtitle => 'A ZIP for feedback or backup';

  @override
  String get featuresExportUnavailable => 'Can’t export over this connection';

  @override
  String get featuresExportRemoteHint =>
      'Logs aren’t available over DSH Remote. Export them from DSH Web on your computer.';

  @override
  String get featuresExportShareHint => 'Attach to feedback or send to yourself';

  @override
  String get featuresExportSaveDownloads => 'Save to Downloads';

  @override
  String get featuresExportDownloadsHint => 'Save in Downloads/DSH-Go';

  @override
  String get featuresExportContents => 'All records and attachments from this chat and its subagents';

  @override
  String get featuresSkillUseHere => 'Use in chat';

  @override
  String get featuresSkillUseNew => 'New chat';

  @override
  String get featuresSkillsCallHint => 'Type /skill-name to use';

  @override
  String get featuresSkillsReadFailed => 'Couldn’t load skills';

  @override
  String get featuresSkillsEmpty => 'No skills in this chat yet';

  @override
  String get featuresSkillsEmptyHint => 'Skills in .dsh/skills appear here';

  @override
  String get featuresSkillsSourceHint => 'From the project’s and ~/.dsh skills folders';

  @override
  String featuresSkillUsage(String usage) {
    return 'For: $usage';
  }

  @override
  String get featuresSkillManual => 'Manual only';

  @override
  String featuresArtifactsSemantic(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Output files, $count files, view all',
      one: 'Output files, 1 file, view all',
    );
    return '$_temp0';
  }

  @override
  String get featuresArtifactsTitle => 'Output files';

  @override
  String featuresArtifactsAllCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'All $count', one: 'All 1');
    return '$_temp0';
  }

  @override
  String featuresArtifactsCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count files', one: '1 file');
    return '$_temp0';
  }

  @override
  String get featuresArtifactsNoFiles => 'No files yet';

  @override
  String featuresArtifactsTotal(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count files · Delivered and generated',
      one: '1 file · Delivered and generated',
    );
    return '$_temp0';
  }

  @override
  String get featuresArtifactsEmpty => 'No output files yet';

  @override
  String get featuresArtifactsEmptyHint => 'Files delivered or generated by AI appear here';

  @override
  String get featuresListSeparator => ', ';

  @override
  String featuresErrorReason(String title, String reason) {
    return '$title: $reason';
  }

  @override
  String featuresYearDate(int year, String date) {
    return '$date, $year';
  }

  @override
  String featuresDateWeekdayTime(String date, String week, String time) {
    return '$week, $date $time';
  }

  @override
  String featuresDateWeekday(String date, String day) {
    return '$day, $date';
  }

  @override
  String featuresOnceDescription(String rule, String date, String time) {
    return '$rule · $date $time';
  }

  @override
  String featuresCronMonthSuffix(String months) {
    return ' ($months)';
  }

  @override
  String featuresRuleIntervalSeconds(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Every $count seconds',
      one: 'Every second',
    );
    return '$_temp0';
  }

  @override
  String featuresRuleIntervalMinutes(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Every $count minutes',
      one: 'Every minute',
    );
    return '$_temp0';
  }

  @override
  String featuresRuleIntervalHours(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Every $count hours', one: 'Every hour');
    return '$_temp0';
  }

  @override
  String featuresSchedulesActiveCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Active $count', one: 'Active 1');
    return '$_temp0';
  }

  @override
  String featuresSchedulesEndedCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Ended $count', one: 'Ended 1');
    return '$_temp0';
  }

  @override
  String featuresScheduleRetention(int days, int count) {
    String _temp0 = intl.Intl.pluralLogic(days, locale: localeName, other: 'Last $days days', one: 'Last 1 day');
    String _temp1 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'up to $count entries',
      one: 'up to 1 entry',
    );
    return '$_temp0, $_temp1';
  }

  @override
  String featuresScheduleRetentionUnknown(int days) {
    String _temp0 = intl.Intl.pluralLogic(days, locale: localeName, other: 'Last $days days', one: 'Last 1 day');
    return '$_temp0, entry limit unavailable';
  }

  @override
  String featuresArtifactsDeliveredTurn(int turn) {
    return 'Turn $turn · Delivered';
  }

  @override
  String featuresArtifactsGeneratedTurn(int turn) {
    return 'Turn $turn · Generated';
  }

  @override
  String featuresPresetCreateRequest(String name, String id, String directory) {
    return 'Create agent preset “$name” ($id): Write these two files verbatim in the workspace, then use plugin_manager’s install_bundle to install the `$directory` directory. Do only this.\n\n';
  }

  @override
  String featuresPresetUpdateRequest(String name, String id, String replacing, String directory) {
    return 'Update agent preset “$name” ($id): Write these two files verbatim in the workspace. Use plugin_manager to remove bundle `$replacing`, then use install_bundle to install the `$directory` directory. Do only this.\n\n';
  }

  @override
  String featuresZoneThisPhone(String city) {
    return '$city · This phone';
  }

  @override
  String get featuresPermissionResetHint => 'The new-chat default is no longer valid';

  @override
  String get featuresPermissionResetDefault => 'Restore default';

  @override
  String get feelSection => 'Sounds & haptics';

  @override
  String get feelHaptics => 'Haptic feedback';

  @override
  String get feelHapticsHint =>
      'A light tap when you press or switch; done, waiting for your OK, a question and an error each have their own rhythm';

  @override
  String get feelStreamHaptics => 'Haptics while replying';

  @override
  String get feelStreamHapticsHint =>
      'Felt as a reply comes in: words faintly, a new paragraph a little firmer, code crisper, a tap as each tool starts and returns';

  @override
  String get feelStreamHapticsCoarse =>
      'This phone\'s vibration motor can\'t play faint beats in quick succession without them blurring into a buzz, so it keeps to taps, switches and outcomes';

  @override
  String get feelSounds => 'UI sounds';

  @override
  String get feelSoundsHint =>
      'Short sounds when you send, when a reply finishes or you stop it, when something waits for your OK, for questions, errors, switches, long presses, voice and switching modes. They follow the media volume (the volume keys set it in the app) and stay quiet while the phone is on silent or vibrate';

  @override
  String get feelSoundsHintIos =>
      'Short sounds when you send, when a reply finishes or you stop it, when something waits for your OK, for questions, errors, switches, long presses, voice and switching modes. They follow the ringer volume and stay quiet in silent mode';

  @override
  String get feelLaunchSound => 'Launch sound';

  @override
  String get feelLaunchSoundHint => 'A short sound with the launch screen when the app opens';

  @override
  String get searchKwFeelHaptics => 'vibration,vibrate,haptics,taptic,touch feedback';

  @override
  String get searchKwFeelSounds => 'sound,sounds,sound effects,chime,audio,silent,volume,media volume,ringer';

  @override
  String get searchKwFeelLaunchSound => 'launch sound,startup sound,splash,launch screen,chime';

  @override
  String get fileImageName => 'image';

  @override
  String get fileSharedText => 'Shared text.txt';

  @override
  String get fileChatFallback => 'chat';

  @override
  String get fileUploadToHost => 'Send files to the computer';

  @override
  String get fileUploadToHostHint => 'Into this conversation’s workspace on the computer, uncompressed';

  @override
  String fileUploadProgress(int done, int total, String name) {
    return 'Sending $done/$total: $name';
  }

  @override
  String fileUploadDone(String names) {
    return 'Sent to the computer: $names';
  }

  @override
  String get fileUploadFailed => 'Couldn’t send to the computer';

  @override
  String get fileSharingTitle => 'Ubuntu directory sharing';

  @override
  String get fileSharingWorkspaceTitle => 'Share workspace directory';

  @override
  String get fileSharingWorkspaceHint =>
      'Let external file managers or apps read and write /root/workspace while the engine runs.';

  @override
  String get fileSharingWorkspaceActive => 'Enabled: SAF-compatible apps can access /root/workspace.';

  @override
  String get fileSharingRootMaintenanceTitle => 'Ubuntu rootfs (maintenance mode)';

  @override
  String get fileSharingRootMaintenanceHint =>
      'Advanced: stops the engine and locks startup so file managers can repair system libraries or config in rootfs.';

  @override
  String get fileSharingRootMaintenanceActive =>
      'Maintenance mode active: engine startup is locked. Turn off when done.';

  @override
  String get fileSharingOpenFilesTitle => 'Open in file manager';

  @override
  String get fileSharingOpenFilesHint => 'Exposed via Android SAF only; this directory will not appear over USB (MTP).';

  @override
  String get fileSharingWorking => 'Working…';

  @override
  String get fileSharingEnableRootTitle => 'Turn on Ubuntu rootfs maintenance mode?';

  @override
  String get fileSharingEnableRootBody =>
      'This stops Ubuntu and the DSH engine completely and locks engine startup so external edits won\'t collide with a running container.\n\nThe full rootfs (including system libraries, scripts, and config) will be exposed to SAF file managers you authorize. Turn maintenance mode off right after repairs to resume starting the engine.';

  @override
  String get fileSharingEnableRootConfirm => 'Stop engine and enable';

  @override
  String get fileSharingDisableRootTitle => 'Turn off maintenance mode and resume';

  @override
  String get fileSharingBannerTitle => 'Ubuntu rootfs maintenance mode is on';

  @override
  String get fileSharingBannerBody =>
      'Engine startup is locked while rootfs is exposed to external file managers. Turn it off once repairs are done.';

  @override
  String get fileSharingBannerOpen => 'Mount guide';

  @override
  String get fileSharingBannerExitAndStart => 'Exit and start engine';

  @override
  String get fileSharingBannerExitOnly => 'Exit maintenance';

  @override
  String get fileSharingMountGuideTitle => 'How to mount DSH Pocket folders';

  @override
  String get fileSharingMountGuideBody =>
      'Your system doesn\'t expose a built-in DocumentsUI picker (common on some custom Android ROMs). Mount manually with a SAF file manager:\n\n1. Open MT Manager or Material Files\n2. Choose \"Add local storage\" / \"Storage Access Framework\" in the sidebar\n3. Select the DSH Pocket workspace or rootfs entry to grant access\n\nNote: this folder won\'t appear over USB (MTP). Turning the switch off immediately revokes access for saved bookmarks.';

  @override
  String get fileSharingMountGuideEnableFirst =>
      'Turn on Workspace sharing or Ubuntu rootfs maintenance mode first, then mount from your file manager.';

  @override
  String get fileSharingFailureAction => 'Rootfs maintenance';

  @override
  String get fileSharingEngineLocked => 'Rootfs maintenance mode (startup locked)';

  @override
  String get fileSharingUnavailable => 'Ubuntu directory sharing isn\'t supported in this version. Update the app.';

  @override
  String get fileSharingSaveFailed => 'Couldn\'t save directory sharing setting. Try again.';

  @override
  String get fileSharingErrorLocked => 'Rootfs maintenance mode is on. Turn it off before starting the engine.';

  @override
  String get fileSharingErrorFailed => 'Operation didn\'t finish. Check engine status and logs.';

  @override
  String get harmonyUnknownResults =>
      'Some tool calls were interrupted with unknown outcomes (they may have run). Review them before using tools again.';

  @override
  String get harmonyUnknownResultsReview => 'Review';

  @override
  String get harmonyUnknownResultsTitle => 'These tool calls have unknown results';

  @override
  String harmonyUnknownResultsBody(String tools) {
    return '$tools\n\nThe app was interrupted while waiting, so these calls may have already run—check first (e.g., if files changed).\n\nContinuing won\'t rerun them or mark them as succeeded.';
  }

  @override
  String get harmonyUnknownResultsContinue => 'Continue this conversation';

  @override
  String get harmonyUnknownResultsChanged => 'Something changed. Please look again.';

  @override
  String get harmonyUnknownResultsFailed => 'Couldn\'t confirm that. Try again.';

  @override
  String get harmonyCallsNotRecorded =>
      'Local engine can\'t track tool state, so tool calls are paused. Restart the engine and try again.';

  @override
  String get harmonyAccessSubtitle => 'What each feature needs from HarmonyOS';

  @override
  String get harmonyNotifyWhy => 'While the app is running, tells you when a reply ends or needs you';

  @override
  String get harmonyKwSystemAccess => 'permissions,grant,microphone,notification permission,reply alerts,voice input';

  @override
  String get harmonyBackgroundSubtitle => 'On-device chats pause soon after the app leaves the screen';

  @override
  String get harmonyBackgroundAway => 'When the app leaves the screen';

  @override
  String get harmonyBackgroundLocal =>
      'Active chats pause shortly after leaving the screen (timing is up to the system) and try to resume when you return';

  @override
  String get harmonyBackgroundRemoteTitle => 'Connected remote host';

  @override
  String get harmonyBackgroundRemote => 'Replies there keep running';

  @override
  String get harmonyBackgroundLong => 'Long tasks';

  @override
  String get harmonyBackgroundStay => 'Keep the app on screen';

  @override
  String get harmonyBackgroundUseRemote => 'Or run them on a connected remote host';

  @override
  String get harmonyEngineBackgroundHint => 'The on-device engine pauses soon after the app leaves the screen';

  @override
  String get harmonyKwBackground => 'background activity,keep alive,suspended,paused,killed';

  @override
  String get harmonyPausedInBackground => 'May have paused in the background';

  @override
  String get harmonyAlertsRequirement =>
      'Alerts only fire while the app is running; HarmonyOS quickly suspends it off-screen, pausing alerts';

  @override
  String get harmonyLiveUnavailable => 'This version has no progress notification';

  @override
  String get harmonySchedulesLocal =>
      'On-device schedules only fire while the app is running—they won\'t trigger while suspended';

  @override
  String get harmonyPageUnavailable => 'This page isn\'t available in this version';

  @override
  String get harmonyNotificationSettingsFailed =>
      'Couldn’t open system settings. Turn on notifications in Settings → Notifications & status bar → DSH Go.';

  @override
  String get harmonySearchUnavailable => 'This isn\'t available in this version';

  @override
  String get harmonyCredentialsSection => 'Keys';

  @override
  String get harmonyCredentialsUnreadable => 'Saved keys can’t be read';

  @override
  String get harmonyCredentialsUnreadableHint =>
      'Saved keys can’t be read. Clear them in Settings → Privacy and sharing, then try again.';

  @override
  String get harmonyCredentialsClear => 'Clear saved keys';

  @override
  String get harmonyCredentialsClearBody =>
      'Retrying won\'t fix this—you\'ll need to clear and start fresh.\n\nRemoves saved API keys, DSH Remote and forum sign-ins, and SSH passwords/keys (you\'ll need to re-enter them). Existing shared links stay up, but this phone can\'t delete them anymore. Chats and hosts stay. Can\'t be undone.';

  @override
  String get harmonyCredentialsClearAction => 'Clear keys';

  @override
  String get harmonyCredentialsCleared => 'Cleared. Enter them or sign in again.';

  @override
  String get harmonyCredentialsClearFailed => 'Couldn’t clear. Try again.';

  @override
  String get harmonyIconChangeFailed =>
      'Couldn’t change it. The launcher icon can’t change under a custom theme or in an app twin.';

  @override
  String get harmonyEngineUnclean => 'Didn\'t exit cleanly';

  @override
  String get harmonyFailureUnclean => 'The engine didn\'t exit cleanly';

  @override
  String get harmonyFailureUncleanHint =>
      'Cause unknown—the system may have closed the app, you may have swiped it away, or the engine crashed.';

  @override
  String get harmonyFailureHeld =>
      'Failed several times in a row, so auto-start is paused. Try starting manually or use another mode.';

  @override
  String get harmonyResetKept =>
      'Hosts, app settings, and saved keys stay safe. The app will reopen and finish the reset on startup.';

  @override
  String get harmonyResetReopening => 'Reset saved. The app is reopening';

  @override
  String get harmonyResetCommittedTitle => 'The app still needs to reopen';

  @override
  String get harmonyResetCommittedBody =>
      'Reset is queued and will finish on next launch. Reopen now, or close and open it yourself.';

  @override
  String get harmonyResetUnknownTitle => 'Not sure the reset was saved';

  @override
  String get harmonyResetUnknownBody =>
      'Reopen the app: if queued, the reset will finish; otherwise your chats and files are untouched.';

  @override
  String get harmonyResetNotCommittedTitle => 'Nothing was reset';

  @override
  String get harmonyResetNotCommittedBody =>
      'Your chats and files are still there. The engine has stopped and comes back when the app reopens.';

  @override
  String get harmonyResetInstalling => 'The runtime is installing. Try again once it\'s done';

  @override
  String get harmonyResetOlderPendingTitle => 'A reset is already waiting';

  @override
  String get harmonyResetOlderPendingBody => 'Reopen the app to finish it. These choices weren\'t applied.';

  @override
  String get harmonyReopenApp => 'Reopen';

  @override
  String get harmonyResetPendingTitle => 'The reset isn\'t finished';

  @override
  String get harmonyResetPendingBody => 'Reopen the app to go on. The local engine won\'t start until then.';

  @override
  String get harmonyResetFinishing => 'Finishing the reset';

  @override
  String get harmonyResetDone => 'The runtime has been reset';

  @override
  String get harmonyResetMaybeDone => 'App reopened. If your chats are still here, the reset didn\'t apply—try again.';

  @override
  String get harmonyUninstallHint => 'Deletes the unpacked runtime and local data';

  @override
  String get harmonyUninstallBody =>
      'Also deletes local chats, workspaces, plugins, settings, UI config, and skills, then reopens the app.\n\nThe bundled runtime stays inside the app package until you uninstall the app.';

  @override
  String get harmonyKwEngineUninstall => 'uninstall,remove runtime,clear local data';

  @override
  String get harmonyUpdateNoticeTitle => 'See the release page for how to get it';

  @override
  String get harmonyUpdateNoticeText =>
      'HarmonyOS can\'t update inside the app, and the release page may not have a HarmonyOS package yet.';

  @override
  String get harmonyUpdateNoticeNoPage => 'This version has no download page yet. Check again later.';

  @override
  String get harmonyLiveTitle => 'Progress notification';

  @override
  String get harmonyLiveSwitch => 'Show a progress notification';

  @override
  String get harmonyLiveSubtitle => 'Keeps one status notification while a conversation runs';

  @override
  String get harmonyLiveFooter => 'This is a plain notification. It stops updating once the system suspends the app.';

  @override
  String get harmonyLockScreenPrivacy =>
      'Lock screen content visibility is controlled by the system—check its lock screen notification settings';

  @override
  String get harmonyLiveBlockedTitle => 'The system isn\'t allowing progress notifications';

  @override
  String get harmonyLiveBlockedText => 'Turn on notifications for DSH Go in system settings';

  @override
  String get harmonyAlertsOffTitle => 'Alert notifications are off';

  @override
  String get harmonyAlertsOffText => 'You won\'t be alerted when a reply finishes or needs your approval';

  @override
  String get harmonyEnableBanner => 'Banners are off by default. To see them, turn on banner notifications';

  @override
  String get harmonyKwNotifyLive => 'progress notification,notification progress,status bar progress';

  @override
  String get harmonyTerminalNoPty => 'This engine has no interactive terminal. Connect to an SSH host for one';

  @override
  String get harmonyTerminalSupportedHosts => 'Available on SSH hosts';

  @override
  String get harmonyPluginRemoveRefused => 'This engine can\'t remove plugins';

  @override
  String get harmonyPluginRefusedHint =>
      'You can turn bundled plugins on or off, or connect a computer to manage plugins';

  @override
  String get harmonyVoiceLocalLine => 'On-device HarmonyOS has no voice model';

  @override
  String get harmonyPasswordStorageHelp => 'Saved only on this phone, encrypted by the system keystore';

  @override
  String get harmonyKeyStorageHelp =>
      'Saved only on this phone, encrypted by the system keystore. Supports Ed25519, RSA and ECDSA.';

  @override
  String get harmonyUsageNotSent => 'Usage statistics aren\'t sent on HarmonyOS for now';

  @override
  String get harmonyVoiceSystemHint => 'Uses the system\'s speech recognition';

  @override
  String get harmonyVoiceSystemHintChinese => 'Uses the system\'s speech recognition, Chinese only';

  @override
  String get harmonyVoiceAutoHint =>
      'Uses DeepSeek when you\'re signed in or have an API key, otherwise the system\'s speech recognition';

  @override
  String get harmonyVoiceSystemUnavailable => 'The system\'s speech recognition isn\'t available';

  @override
  String get harmonyNetworkRelayOnly => 'This version goes through the relay, end-to-end encrypted the whole way.';

  @override
  String get harmonyNetworkFallbackRelayOnly => 'This version only uses the relay';

  @override
  String get harmonySetupStay => 'Stay on this page while it installs';

  @override
  String get harmonyLaunchEmbedded => 'Inside the app';

  @override
  String get harmonyLaunchNodeExited => 'The engine exited';

  @override
  String get harmonyKwAccent => 'color,colour,accent,palette';

  @override
  String get harmonyKwPets => 'pet,pets,companion,whale';

  @override
  String get harmonyKwVoice => 'speech recognition,dictation,microphone,mic,voice';

  @override
  String get harmonyBackgroundSubtitleLong =>
      'A running conversation tries to keep going after the app leaves the screen';

  @override
  String get harmonyBackgroundLocalLong =>
      'Can request a background task so chats keep running (shown in the notification bar).\n\nIf denied or reclaimed by the system, the chat pauses and tries to resume when you return';

  @override
  String get harmonyEngineBackgroundHintLong => 'A running conversation tries to keep going after you leave the screen';

  @override
  String get harmonyAlertsRequirementLong =>
      'Alerts work while a chat runs in the background, and stop once the system suspends the app';

  @override
  String get harmonySaveToFile => 'Save to file';

  @override
  String get harmonySaveChooseLocation => 'Choose where to save';

  @override
  String get harmonySaving => 'Saving…';

  @override
  String get harmonySaved => 'Saved';

  @override
  String get harmonyCommandExportDescription => 'Export this chat’s full history as a ZIP to share or save to a file';

  @override
  String get harmonySafeEnterTitle => 'Start in Safe mode?';

  @override
  String get harmonySafeEnterBody =>
      'Starts with bundled defaults and skips your installed plugins. Your chats and original settings remain untouched.';

  @override
  String get harmonySafeReopenNote => 'Replies in progress stop, and the app reopens.';

  @override
  String get harmonyRestoredReopening => 'Restored the last good configuration. The app is reopening';

  @override
  String harmonySafeRepairPrompt(String what) {
    return 'My DSH has a problem in normal mode ($what). It\'s in Safe mode now, on the default configuration that comes with the app, and my own configuration is untouched. Find the cause, and tell me what you\'d change before changing it.';
  }

  @override
  String get harmonyRemindersTitle => 'Alarms and timers';

  @override
  String get harmonyRemindersCanHint =>
      'Handled by the system without waking the engine. If the system declines it, the AI will let you know';

  @override
  String get harmonyRemindersNoBuild => 'This version doesn\'t have system reminders';

  @override
  String get harmonyRemindersNoDevice => 'This device doesn\'t have system reminders';

  @override
  String get harmonyReminderSet => 'Reminder set';

  @override
  String get harmonyReminderRefused =>
      'System declined the reminder—nothing set (may be at its limit or unavailable here).';

  @override
  String get harmonyPluginVoiceUnavailable => 'This device can\'t listen for you';

  @override
  String get hiveTitle => 'Hive';

  @override
  String get hiveSubtitle => 'See where your agents are and what they do, and put some to work together';

  @override
  String get hiveYou => 'You';

  @override
  String get hiveOnline => 'Online';

  @override
  String get hiveBusy => 'Working';

  @override
  String get hiveIdle => 'Idle';

  @override
  String get hiveWaitsForYou => 'Waits for you';

  @override
  String hiveCounts(int devices, int agents, int busy) {
    return '$devices devices · $agents agents · $busy working';
  }

  @override
  String hiveCountsQuiet(int devices, int agents) {
    return '$devices devices · $agents agents';
  }

  @override
  String get hiveLastHour => 'Last hour';

  @override
  String hiveBackToNow(String time) {
    return '$time · Back to now';
  }

  @override
  String get hiveJustNow => 'Just now';

  @override
  String hiveSecondsAgo(int count) {
    return '${count}s ago';
  }

  @override
  String hiveMinutesAgo(int count) {
    return '${count}m ago';
  }

  @override
  String hiveHoursAgo(int count) {
    return '${count}h ago';
  }

  @override
  String hiveDaysAgo(int count) {
    return '${count}d ago';
  }

  @override
  String hiveClaimed(String task) {
    return 'took “$task”';
  }

  @override
  String hiveFinished(String task) {
    return 'finished “$task”';
  }

  @override
  String hiveGaveBack(String task) {
    return 'gave back “$task”';
  }

  @override
  String hiveAsksYou(String question) {
    return 'asks you: $question';
  }

  @override
  String hiveWaitsOn(String task) {
    return 'Waits for you: $task';
  }

  @override
  String hiveDoing(String agent, String task) {
    return '$agent: $task';
  }

  @override
  String get hiveAllDone => 'All done';

  @override
  String get hiveNobodyYet => 'Free to take';

  @override
  String get hiveStopped => 'Stopped';

  @override
  String hiveNoTasks(String agent) {
    return '$agent is working out the parts';
  }

  @override
  String get hiveNewRoom => 'New room';

  @override
  String get hiveNewRoomHint => 'What should come of it?';

  @override
  String get hiveNewRoomWho => 'Who joins';

  @override
  String get hiveNewRoomWhere => 'Which folder';

  @override
  String get hiveNewRoomHome => 'Home folder';

  @override
  String get hiveNewRoomStart => 'Start';

  @override
  String get hiveEmptyTitle => 'Nothing done together yet';

  @override
  String get hiveEmptyText =>
      'Put a few agents in a room and say what should come of it. They split the work themselves.';

  @override
  String get hiveNoAgents => 'No agents here yet';

  @override
  String get hiveNoAgentsText => 'Connect a computer, or install an agent in Settings, and it moves in.';

  @override
  String hiveSayTo(String name) {
    return 'Say to $name…';
  }

  @override
  String get hiveEverybody => 'everybody';

  @override
  String get hiveOpenChat => 'Open chat';

  @override
  String get hiveNewChatWith => 'New chat';

  @override
  String get hiveFilesAdd => 'Add pictures or files';

  @override
  String get hiveFilesPictures => 'Pictures';

  @override
  String get hiveFilesFiles => 'Files';

  @override
  String hiveFilesTooMany(int count) {
    return 'Up to $count at a time';
  }

  @override
  String hiveFilesTooBig(String size) {
    return 'Those over $size were left out';
  }

  @override
  String get hiveFilesFailed => 'Could not be read';

  @override
  String hiveFilesRemove(String name) {
    return 'Remove $name';
  }

  @override
  String get hiveFilesElsewhere => 'On another device';

  @override
  String get hiveFilesOnly => 'See attached';

  @override
  String hiveRecipientKey(String name) {
    return 'To: $name';
  }

  @override
  String get roomMembersTitle => 'Members';

  @override
  String get roomMemberAway => 'Out of reach';

  @override
  String hiveOpenChatOf(String name) {
    return 'Open $name\'s chat';
  }

  @override
  String get hiveAsksTitle => 'Waiting for you';

  @override
  String hiveAsksMore(int count) {
    return '$count more';
  }

  @override
  String hiveAsksApproveAllOnce(int count) {
    return 'Allow all once ($count)';
  }

  @override
  String get hiveAskWantsLeave => 'needs your OK';

  @override
  String get hiveAskAsksYou => 'asks you';

  @override
  String get hiveAskAllow => 'Allow';

  @override
  String get hiveAskAlways => 'Always allow';

  @override
  String get hiveAskDeny => 'Deny';

  @override
  String hiveAskAllowForRoom(String name) {
    return 'Allow $name in room';
  }

  @override
  String get hiveAskRejectWithReason => 'Deny with reason';

  @override
  String get hiveAskRejectReasonHint => 'Reason to deny…';

  @override
  String get hiveAskOwnWords => 'Answer in your own words…';

  @override
  String get hiveAskFailed => 'Not delivered. Try again';

  @override
  String get hiveModeAsk => 'Ask';

  @override
  String get hiveModeAuto => 'Auto';

  @override
  String get hiveModePlan => 'Plan';

  @override
  String get hiveModeReadOnly => 'Read-only';

  @override
  String get hiveModeBypass => 'Bypass';

  @override
  String hiveModeSemantics(String name, String mode) {
    return '$name permissions: $mode';
  }

  @override
  String hiveSeatModeTitle(String name) {
    return '$name permissions';
  }

  @override
  String get hiveNewRoomPermissions => 'Permissions';

  @override
  String get hiveKeyTooltip => 'Hive';

  @override
  String hiveKeyRoom(String room) {
    return 'Back to “$room”';
  }

  @override
  String get hiveSend => 'Send';

  @override
  String get hiveClose => 'Close';

  @override
  String hiveExchanged(int count) {
    return '$count messages';
  }

  @override
  String get hiveThisDevice => 'In your hand';

  @override
  String get hiveConnected => 'Connected';

  @override
  String roomMembers(int agents) {
    return '$agents agents and you';
  }

  @override
  String get roomBoard => 'Tasks';

  @override
  String roomProgress(int total, int done) {
    return '$done of $total done';
  }

  @override
  String get roomNobody => 'Nobody yet';

  @override
  String get roomYourCall => 'Your call';

  @override
  String roomTook(String agent, int minutes) {
    return '$agent took $minutes min';
  }

  @override
  String get roomGiveTo => 'Give it to';

  @override
  String roomAddTo(String agent) {
    return 'Add a word for $agent…';
  }

  @override
  String roomAbout(String task, String text) {
    return '“$task”: $text';
  }

  @override
  String roomWhole(int count) {
    return 'Read it all · $count characters';
  }

  @override
  String get roomLess => 'Less';

  @override
  String roomWorking(String agent, String task) {
    return '$agent: $task';
  }

  @override
  String get roomPaused => 'Everybody stopped. Say something and they go on';

  @override
  String get roomAddTask => 'Add a task';

  @override
  String get roomStopAll => 'Stop everybody';

  @override
  String get roomOther => 'Something else…';

  @override
  String roomFailed(String reason) {
    return 'Not delivered: $reason';
  }

  @override
  String roomWaitsFor(String task) {
    return 'After “$task”';
  }

  @override
  String hiveTrouble(String reason) {
    return 'could not go on: $reason';
  }

  @override
  String get hiveAfresh => 'lost its conversation and goes on in a new one';

  @override
  String get roomNewTask => 'What needs doing?';

  @override
  String roomHeldUp(String agent) {
    return '$agent waits for your permission';
  }

  @override
  String hiveStuck(String task) {
    return 'Stuck at “$task”';
  }

  @override
  String roomStuck(String task) {
    return 'Stuck at “$task”. Say a word and it goes on';
  }

  @override
  String hiveStill(int minutes) {
    return 'nothing for $minutes min';
  }

  @override
  String hiveStillWho(String agent, int minutes) {
    return '$agent: nothing for $minutes min';
  }

  @override
  String get hiveHow => 'How';

  @override
  String get hiveHowSplit => 'Split it';

  @override
  String get hiveHowSplitAbout => 'Parts, one each';

  @override
  String get hiveHowEach => 'Each alone';

  @override
  String get hiveHowEachAbout => 'Several answers, one conclusion';

  @override
  String hiveNewRoomSplit(String agent) {
    return '$agent works out the parts, the others take them. Permissions can be set per agent now or anytime in the room.';
  }

  @override
  String get hiveNewRoomFirst => 'Who starts';

  @override
  String hiveNewRoomSplitWith(String agent, String others) {
    return '$agent works out the parts while $others read up on it; the others take what is left. Permissions can be set per agent now or anytime in the room.';
  }

  @override
  String hiveNewRoomEach(String agent) {
    return 'None sees the others; when all are done, $agent puts them together. Permissions can be set per agent.';
  }

  @override
  String get hiveNewRoomElsewhere => 'On another device: the folder of the same name, else home';

  @override
  String get hiveAcross => 'Talk across devices';

  @override
  String get hiveAcrossAbout => 'Through this phone: ask each other, share rooms';

  @override
  String roomAway(String agents) {
    return 'Out of reach: $agents. They go on when back';
  }

  @override
  String get hiveLook => 'Have another agent look';

  @override
  String get hiveLookHint => 'It looks on its own; what it finds comes back here';

  @override
  String get hiveLookFocus => 'What to look at? May be left empty';

  @override
  String get hiveLookGo => 'Ask';

  @override
  String hiveLookAsk(String agents) {
    return 'Have $agents look over what you just did, on its own. Then tell me what it found, what you agree with and what you changed.';
  }

  @override
  String hiveLookAskFocus(String agents, String focus) {
    return 'Have $agents look over what you just did, on its own, above all: $focus. Then tell me what it found, what you agree with and what you changed.';
  }

  @override
  String hiveViewOf(String agent) {
    return 'What $agent thinks';
  }

  @override
  String hiveThinking(String agents) {
    return '$agents: still thinking';
  }

  @override
  String get roomSee => 'Take a look';

  @override
  String get roomSideOpen => 'Room details';

  @override
  String roomSideStarted(String ago) {
    return 'Started $ago';
  }

  @override
  String get roomSideTasks => 'Tasks';

  @override
  String get roomSideSaid => 'Messages';

  @override
  String get roomSideTime => 'Time';

  @override
  String roomSpanMinutes(int minutes) {
    return '$minutes min';
  }

  @override
  String roomSpanHours(int hours, int minutes) {
    return '$hours h $minutes min';
  }

  @override
  String roomSideSayTo(String agent) {
    return 'Speak to $agent';
  }

  @override
  String get roomSideFiles => 'Pictures and files';

  @override
  String get roomSideFolder => 'Working folder';

  @override
  String get roomSideCopyFolder => 'Copy working folder';

  @override
  String get roomLiveThinking => 'Thinking…';

  @override
  String roomLiveBefore(String what) {
    return 'Before: $what';
  }

  @override
  String get roomMade => 'Results';

  @override
  String get roomMadeGone => 'The file is gone, or too large to show here';

  @override
  String get roomMadeNoPreview => 'This kind of file cannot be shown here';

  @override
  String get hiveNowTitle => 'Now';

  @override
  String hiveLastHourCount(int count) {
    return '$count events';
  }

  @override
  String get roomDigestProgress => 'Progress';

  @override
  String get roomDigestStuck => 'Held up';

  @override
  String get roomDigestYours => 'Yours';

  @override
  String get roomDigestNothing => 'Nothing is done yet';

  @override
  String roomDigestSilent(String agent, String task, int minutes) {
    return '$agent has been silent on “$task” for $minutes min';
  }

  @override
  String roomDigestWaits(String task, String other) {
    return '“$task” waits for “$other”';
  }

  @override
  String get roomChronicleTitle => 'Chronicle';

  @override
  String roomChronicleGap(String span) {
    return 'Idle for $span';
  }

  @override
  String roomChronicleSteps(int count) {
    return '$count steps on';
  }

  @override
  String roomChronicleSaid(int count) {
    return '$count messages';
  }

  @override
  String roomChronicleMore(int count) {
    return '$count earlier';
  }

  @override
  String hiveMsgInRoomToYou(String room) {
    return 'to you in “$room”';
  }

  @override
  String hiveMsgInRoomToAll(String room) {
    return 'in “$room”';
  }

  @override
  String hiveMsgOpenedRoom(String room) {
    return 'opened “$room”';
  }

  @override
  String hiveMsgEachAlone(String room) {
    return 'each alone in “$room”';
  }

  @override
  String hiveMsgAssignedInRoom(String room) {
    return 'assigned a task in “$room”';
  }

  @override
  String hiveMsgAnsweredInRoom(String room) {
    return 'answered in “$room”';
  }

  @override
  String get hiveMsgTookOver => 'took over';

  @override
  String get hiveMsgCompletedTask => 'completed';

  @override
  String get hiveMsgTaskOffer => 'free task';

  @override
  String get hiveMsgTaskAssigned => 'task assigned';

  @override
  String get hiveMsgTaskReminder => 'reminder';

  @override
  String get hiveMsgTaskRefusedNote => 'The previous action wasn\'t allowed; try another way or ask';

  @override
  String get hiveMsgSynthesize => 'synthesize';

  @override
  String get hiveMsgFinalReview => 'all done · review';

  @override
  String get hiveMsgFinalReviewBody =>
      'All tasks are done. Check that the whole holds together and summarize the result.';

  @override
  String get hiveMsgNotice => 'Hive message';

  @override
  String get hiveMsgEmptyReply => 'Finished without saying anything';

  @override
  String hiveMsgContextTasks(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tasks', one: '1 task');
    return '$_temp0';
  }

  @override
  String hiveMsgContextNews(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count updates', one: '1 update');
    return '$_temp0';
  }

  @override
  String hiveMsgContextRoom(String room) {
    return '“$room”';
  }

  @override
  String get hiveMsgTaskYours => 'yours';

  @override
  String hiveMsgTaskDoneBy(String who) {
    return 'done by $who';
  }

  @override
  String hiveMsgTaskDoingBy(String who) {
    return '$who working';
  }

  @override
  String get hiveMsgSessionReset => 'New session started for this room';

  @override
  String get roomPrivateChat => 'Private chat';

  @override
  String get roomMemberChat => 'Member chat';

  @override
  String get hostDetailsConnectionType => 'Connection type';

  @override
  String get hostDetailsSshNetworkHint =>
      'Uses an SSH tunnel. LAN / P2P route inspection and latency measurements are not available for this connection.';

  @override
  String get hubSessionDetails => 'Chat details';

  @override
  String get hubTerminal => 'Terminal';

  @override
  String get hubSessionNoTurns => 'No complete turns yet';

  @override
  String get hubSessionElapsed => 'Time';

  @override
  String get hubSessionSteps => 'Steps';

  @override
  String get hubSessionChangedFiles => 'Files changed';

  @override
  String get hubSessionTrajectoryHint => 'Steps and time for each turn appear here';

  @override
  String get hubSessionLoadEarlier => 'Load earlier turns';

  @override
  String get hubSessionShowInChat => 'Show in chat';

  @override
  String get hubSessionShowSteps => 'Show steps';

  @override
  String get hubSessionError => 'Error';

  @override
  String get hubSessionInterrupted => 'Interrupted';

  @override
  String get hubSessionOutputLimit => 'Output limit reached';

  @override
  String get hubSessionNoChanges => 'No files changed yet';

  @override
  String get hubSessionShellChangesHint => 'Files changed with shell commands aren’t shown here';

  @override
  String get hubSessionChanges => 'Chat changes';

  @override
  String get hubSessionChangesNote => 'Only changes made with write and edit tools in loaded history are included';

  @override
  String get hubSessionNoGoal => 'No goal or to-dos yet';

  @override
  String get hubSessionGoalHint => 'AI lists to-dos for complex tasks. Follow their progress here';

  @override
  String get hubSessionGoal => 'Goal';

  @override
  String get hubSessionPlanMode => 'Plan mode';

  @override
  String get hubSessionPlanSwitching => 'Switching plan mode';

  @override
  String get hubSessionPlanHint => 'AI plans first, without changing files';

  @override
  String get hubSessionTodos => 'To-dos';

  @override
  String get hubSessionNotStarted => 'Not started';

  @override
  String get hubSessionTokenSpeed => 'tokens/sec';

  @override
  String get hubSessionTurnUsage => 'Usage by turn';

  @override
  String get hubSessionNoSubagents => 'No subagents sent';

  @override
  String get hubSessionDelegations => 'Delegation history';

  @override
  String get hubTabTrajectory => 'Trajectory';

  @override
  String get hubTabChanges => 'Changes';

  @override
  String get hubTabFiles => 'Files';

  @override
  String get hubTabProgress => 'Progress';

  @override
  String get hubTabContext => 'Context';

  @override
  String get hubTabSubagents => 'Subagents';

  @override
  String get hubTabJobs => 'Jobs';

  @override
  String get hubSessionJobs => 'Jobs';

  @override
  String get hubPlugins => 'Plugins';

  @override
  String get hubSettingsFullAccessTitle => 'Turn on Full access?';

  @override
  String get hubSettingsFullAccessBody => 'AI won’t ask before running commands or changing files.';

  @override
  String get hubSettingsStorageTitle => 'Let AI access phone files?';

  @override
  String get hubSettingsStorageAllow => 'Allow access';

  @override
  String get hubSettingsStorageDenied =>
      'Storage access wasn’t granted. Allow “All files access” for DSH Pocket in system settings, then try again.';

  @override
  String get hubSettingsRestartRequired => 'Takes effect after restarting the engine';

  @override
  String get hubSettingsRestartNow => 'Restart now';

  @override
  String get hubSettingsInterface => 'Interface';

  @override
  String get hubSettingsChat => 'Chat';

  @override
  String get hubSettingsAutoCommands => 'Auto-run commands';

  @override
  String get hubSettingsPhoneFiles => 'Access phone files';

  @override
  String get hubSettingsPhoneFilesHint => 'AI can read and write phone storage';

  @override
  String get hubSettingsVisualReplies => 'Visual replies';

  @override
  String get hubSettingsVisualRepliesHint => 'Charts, comparisons and tappable options';

  @override
  String get hubSettingsPhoneControl => 'Phone control';

  @override
  String get hubSettingsPhoneControlHint => 'See your screen and tap for you';

  @override
  String get hubSettingsPreferences => 'Personal preferences';

  @override
  String get hubSettingsAppearance => 'Appearance';

  @override
  String get hubSettingsChatTextSize => 'Chat text size';

  @override
  String get hubSettingsCollapseSteps => 'Collapse steps when done';

  @override
  String get hubSettingsCollapseStepsHint => 'Fold thinking and tool calls into one line';

  @override
  String get hubSettingsWebPhoneLayout => 'Web phone layout';

  @override
  String get hubSettingsWebPhoneLayoutHint => 'Adapt DSH Web to phone screens';

  @override
  String get hubSettingsEngineExtensions => 'Engine and extensions';

  @override
  String get hubSettingsEngine => 'Local engine';

  @override
  String get hubSettingsProviders => 'Models';

  @override
  String get hubSettingsEngineSettings => 'Engine parameters';

  @override
  String get hubSettingsShareConfig => 'Share configuration';

  @override
  String get hubSettingsAllFeatures => 'All features';

  @override
  String get hubSettingsAbout => 'About';

  @override
  String get hubSettingsCommunity => 'Community';

  @override
  String get hubSettingsLicenses => 'Open-source licenses';

  @override
  String get hubSettingsAccount => 'DeepSeek account';

  @override
  String get hubSettingsSigningIn => 'Signing in…';

  @override
  String get hubSettingsInvalidKey => 'Invalid API key. Can’t check balance';

  @override
  String get hubSettingsNoApiKey => 'No API key set';

  @override
  String get hubSettingsApiKeyHint => 'Add an API key to start chatting';

  @override
  String get hubSettingsSignInAccount => 'Sign in to DeepSeek';

  @override
  String get hubSettingsOrApiKey => 'Or add an API key';

  @override
  String get hubPluginShare => 'Share plugin';

  @override
  String get hubPluginDetails => 'Plugin details';

  @override
  String get hubPluginFeatured => 'Editor’s pick';

  @override
  String get hubPluginWebOnly => 'Web only';

  @override
  String get hubPluginStars => 'Stars';

  @override
  String get hubPluginSource => 'Source';

  @override
  String get hubPluginInstalledVersion => 'Installed version';

  @override
  String get hubPluginRequiresDsh => 'Requires DSH';

  @override
  String get hubPluginPackageName => 'Package name';

  @override
  String get hubPluginHomepage => 'Homepage';

  @override
  String get hubPluginRepository => 'Repository';

  @override
  String get hubPluginManageTitle => 'Manage plugin';

  @override
  String get hubPluginManage => 'Manage';

  @override
  String get hubPluginSafeModeInstall => 'Can’t install in Safe mode';

  @override
  String get hubPluginInstallCommand => 'Get install command';

  @override
  String get hubPluginInstallComputer => 'Install on computer';

  @override
  String get hubPluginInstalling => 'Installing…';

  @override
  String get hubPluginAllowBuilds => 'Allow scripts and retry';

  @override
  String get hubPluginRetryInstall => 'Retry install';

  @override
  String get hubPluginOfficial => 'Official DSH';

  @override
  String get hubPluginNotLoaded => 'Couldn’t load';

  @override
  String get hubPluginComponents => 'Components';

  @override
  String get hubPluginSafeModeRemove => 'Can’t uninstall in Safe mode';

  @override
  String get hubPluginRemoveCommand => 'Get uninstall command';

  @override
  String get hubPluginRemoveComputer => 'Uninstall on computer';

  @override
  String get hubPluginUninstall => 'Uninstall';

  @override
  String hubSessionTurns(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count turns', one: '1 turn');
    return '$_temp0';
  }

  @override
  String hubSessionTurnsRunning(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count turns · In progress',
      one: '1 turn · In progress',
    );
    return '$_temp0';
  }

  @override
  String hubSessionStepCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count steps', one: '1 step');
    return '$_temp0';
  }

  @override
  String hubSessionWaitTime(String duration) {
    return 'Waited $duration for you';
  }

  @override
  String hubSessionTurn(int turn) {
    return 'Turn $turn';
  }

  @override
  String hubSessionFileCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Changed $count files',
      one: 'Changed 1 file',
    );
    return '$_temp0';
  }

  @override
  String hubSessionEditCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Edited $count times', one: 'Edited once');
    return '$_temp0';
  }

  @override
  String hubSessionTurnOf(int turn, int total) {
    return 'Turn $turn / $total';
  }

  @override
  String hubSessionCacheHit(String percent) {
    return '$percent cached';
  }

  @override
  String get hubSessionBlocked => 'Blocked';

  @override
  String hubSessionBlockedReason(String reason) {
    return 'Blocked: $reason';
  }

  @override
  String hubSessionTodoSemantics(String content, String status) {
    return '$content, $status';
  }

  @override
  String get hubSettingsStorageBody =>
      'AI can read and change your photos, downloads and documents. The engine restarts once.';

  @override
  String hubSettingsBalance(String amount) {
    return 'Balance $amount';
  }

  @override
  String hubSettingsBalanceLow(String amount) {
    return 'Balance $amount · Low balance';
  }

  @override
  String hubSettingsAccountSemantics(String title, String subtitle) {
    return 'Account: $title, $subtitle';
  }

  @override
  String hubSettingsHostSemantics(String name, String status) {
    return 'Remote host: $name, $status';
  }

  @override
  String get hubSettingsApiKey => 'DeepSeek API key';

  @override
  String hubPluginBrowserFailed(String address) {
    return 'Couldn’t open the browser. Visit $address manually';
  }

  @override
  String hubPluginYearMonth(int year, String month) {
    String _temp0 = intl.Intl.selectLogic(month, {
      '1': 'Jan',
      '2': 'Feb',
      '3': 'Mar',
      '4': 'Apr',
      '5': 'May',
      '6': 'Jun',
      '7': 'Jul',
      '8': 'Aug',
      '9': 'Sep',
      '10': 'Oct',
      '11': 'Nov',
      '12': 'Dec',
      'other': '$month',
    });
    return '$_temp0 $year';
  }

  @override
  String hubPluginUpdateTo(String version) {
    return 'Update to $version';
  }

  @override
  String hubPluginInstallOn(String host) {
    return 'Install on $host';
  }

  @override
  String hubPluginComponentCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count components', one: '1 component');
    return '$_temp0';
  }

  @override
  String get hubPluginComponentSeparator => ', ';

  @override
  String get hubGroupAi => 'AI';

  @override
  String get hubGroupCapabilities => 'Capabilities';

  @override
  String get hubGroupGeneral => 'General';

  @override
  String get hubGroupHosts => 'Hosts';

  @override
  String get hubGroupHelp => 'Help and about';

  @override
  String get hubPersonalization => 'Personalization';

  @override
  String get hubPersonalizationAboutYou => 'About you';

  @override
  String get hubPersonalizationReplies => 'Replies';

  @override
  String get hubPersonalizationWorkStyle => 'Working style';

  @override
  String get hubPrivacy => 'Privacy and sharing';

  @override
  String get hubPrivacySharing => 'Sharing';

  @override
  String get hubInterfaceHome => 'Home';

  @override
  String get hubInterfaceWebHint => 'DSH\'s own web app';

  @override
  String get hubInterfaceOpenWeb => 'Open the web app';

  @override
  String get hubInterfacePhoneLayout => 'Phone layout';

  @override
  String get hubTableTint => 'Table tint';

  @override
  String get hubTableTintFollow => 'Theme';

  @override
  String get hubTableTintFill => 'Tinted';

  @override
  String get hubTableTintNone => 'Plain';

  @override
  String get hubTableTintFillHint => 'Alternating rows, easier to scan long tables';

  @override
  String get hubTableTintFollowHint => 'Header tint only, body follows the reply';

  @override
  String get hubTableTintNoneHint => 'Grid lines only, the lightest';

  @override
  String get hubAbout => 'About DSH Pocket';

  @override
  String get hubAboutAuthor => 'DSH Pocket maintainer';

  @override
  String get hubAboutUpstream => 'Original DSH Go author';

  @override
  String get hubAboutUpstreamRepo => 'DSH Go repository';

  @override
  String get hubAboutPersonalSite => 'Personal website';

  @override
  String get hubAboutWebsite => 'Project home';

  @override
  String get hubAboutBilibili => 'Bilibili profile';

  @override
  String get hubAboutX => 'X profile';

  @override
  String get hubAboutGithub => 'GitHub profile';

  @override
  String get hubAboutNewVersion => 'Update available';

  @override
  String get hubValueSet => 'Set';

  @override
  String get hubValueOff => 'Off';

  @override
  String get hubValueOneStep => 'One step left';

  @override
  String get hubValueAllowed => 'Allowed';

  @override
  String get hubValueNeedsSetup => 'Set up';

  @override
  String hubValueHosts(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count hosts', one: '1 host');
    return '$_temp0';
  }

  @override
  String get hubValueNoHosts => 'None';

  @override
  String hubValuePlugins(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count plugins', one: '1 plugin');
    return '$_temp0';
  }

  @override
  String get hubEngineStartup => 'Startup';

  @override
  String get hubThemeLightDark => 'Light and dark';

  @override
  String get hubSettingsFonts => 'Fonts';

  @override
  String get hubSettingsUiFont => 'Interface font';

  @override
  String get hubSettingsMonoFont => 'Code & terminal font';

  @override
  String get hubSettingsFontSourceHan => 'Source Han Sans · Noto Sans SC';

  @override
  String get hubSettingsFontMaple => 'Maple Mono NF CN';

  @override
  String get hubSettingsFontJetBrains => 'JetBrains Mono';

  @override
  String get hubSettingsFontSystemMono => 'System monospace';

  @override
  String get hubSettingsFontFollowTheme => 'Follow theme';

  @override
  String get hubPermissionPhone => 'Phone';

  @override
  String get hubPermissionPhoneConfirm => 'Phone control confirmation';

  @override
  String get hubHardwareEnterSends => 'Send with hardware Enter';

  @override
  String get hubHardwareEnterSendsHint =>
      'When on, Shift+Enter inserts a new line. The on-screen keyboard keeps newlines; Ctrl/⌘+Enter always sends.';

  @override
  String get hubQuickPanel => 'Swipe-left shortcuts';

  @override
  String get hubQuickPanelSwipe => 'Open with a left swipe';

  @override
  String get hubQuickPanelSwipeHint =>
      'Swipe right to left over the chat. Code blocks, tables and other content that scrolls sideways aren’t affected.';

  @override
  String get hubQuickPanelItems => 'What it lists';

  @override
  String get hubQuickPanelItemsNone => 'Nothing chosen: a left swipe won\'t open it';

  @override
  String easterEggKnockHint(int remaining) {
    String _temp0 = intl.Intl.pluralLogic(
      remaining,
      locale: localeName,
      other: '$remaining knocks left',
      one: '1 knock left',
    );
    return '$_temp0';
  }

  @override
  String easterEggKeepsakePill(int unlocked, int total) {
    return '$unlocked/$total keepsakes';
  }

  @override
  String get easterEggTicketEyebrow => 'DEEP-SEA SONAR · HIDDEN CHANNEL';

  @override
  String get easterEggTicketTitle => 'You found the door under the chimney';

  @override
  String get easterEggTicketBody => 'Welcome to DSH Pocket. Thanks for tapping all the way here.';

  @override
  String get easterEggTicketFirstEcho => 'First echo';

  @override
  String get easterEggTicketHull => 'Hull';

  @override
  String get easterEggTicketBadges => 'Keepsakes';

  @override
  String get easterEggOpenCabinet => 'Open keepsake box';

  @override
  String get easterEggKeepTicket => 'Keep pass';

  @override
  String get easterEggCabinetTitle => 'Deep-sea keepsakes';

  @override
  String get easterEggCabinetSubtitle => 'Quiet marks along the voyage, ready for future flying-fish cards';

  @override
  String get easterEggViewTicket => 'View boarding pass';

  @override
  String get easterEggBadgeUnlit => 'Unlit';

  @override
  String get easterEggBadgeKnockerTitle => 'Chimney Knocker';

  @override
  String get easterEggBadgeKnockerDesc => 'Tapped the maintainer’s name ten times';

  @override
  String get easterEggBadgeNightTitle => 'Night Watch';

  @override
  String get easterEggBadgeNightDesc => 'Tuned in to the deep sea during the quiet hours after midnight';

  @override
  String get easterEggBadgeNightHint => 'Clue: Visit here between midnight and 5:00 AM';

  @override
  String get easterEggBadgeCabinTitle => 'Cabin Confidant';

  @override
  String get easterEggBadgeCabinDesc => 'Someone lives in the Companion Cabin to share the secret';

  @override
  String get easterEggBadgeCabinHint => 'Clue: Invite someone into the Companion Cabin and hear what she says';

  @override
  String get easterEggBadgeVoyagerTitle => 'Horizon Voyager';

  @override
  String get easterEggBadgeVoyagerDesc => 'Visited the project home page or connected a remote host';

  @override
  String get easterEggBadgeVoyagerHint => 'Visit the project home page or connect a remote host';

  @override
  String get easterEggBadgeWorkshopTitle => 'Workshop Creator';

  @override
  String get easterEggBadgeWorkshopDesc => 'Your creation is live in the Workshop for other captains to enjoy';

  @override
  String get easterEggBadgeWorkshopHint => 'Clue: Publish an approved creation in the Workshop';

  @override
  String get stargazerBadgeTitle => 'Stargazer';

  @override
  String stargazerBadgeDesc(String login) {
    return 'Lit a star for DSH Pocket on GitHub · Engraved for @$login';
  }

  @override
  String get stargazerBadgeHint =>
      'Clue: Star DSH Pocket on GitHub and verify on the About page to forge this gilded medal';

  @override
  String get stargazerInviteEyebrow => 'STARGAZER · KEEPSAKE MEDAL';

  @override
  String get stargazerInviteTitle => 'Stargazer Pixel Tag';

  @override
  String get stargazerInviteBody => 'Star on GitHub to inlay the gold star & stamp the back';

  @override
  String get stargazerInviteAction => 'Inspect';

  @override
  String get stargazerPlaqueEyebrow => 'STARGAZER TAG';

  @override
  String get stargazerPlaqueTitle => 'Tap to inspect in 3D';

  @override
  String get stargazerTiltHint => 'Drag 360° to inspect · Flip to view back stamp';

  @override
  String get stargazerSheetTitle => 'Inspect Tag';

  @override
  String get stargazerInspectFront => 'Front';

  @override
  String get stargazerInspectBack => 'Back';

  @override
  String get stargazerInspectZoom => 'Macro';

  @override
  String get stargazerSheetLead =>
      'Every GitHub Star is a beacon guiding this little flying fish farther out to sea. Verify with read-only zero-scope GitHub access to engrave your handle forever.';

  @override
  String get stargazerSignInTitle => 'Connect GitHub to verify Star';

  @override
  String get stargazerSignInLead => 'Reads only your public profile and public star status (no repo or write scopes).';

  @override
  String stargazerVerifySignedIn(String login) {
    return 'Verify @$login & forge medal';
  }

  @override
  String get stargazerConnectAndVerify => 'Connect GitHub & verify';

  @override
  String get stargazerOpenRepo => 'Star DSH Pocket on GitHub';

  @override
  String stargazerChecking(String login) {
    return 'Checking GitHub star status for @$login…';
  }

  @override
  String stargazerNotYetStarred(String login) {
    return 'Connected as @$login, but no star found on the repo yet. Star the repo below, then tap Verify again to forge your medal!';
  }

  @override
  String get stargazerVerifyAgain => 'Starred it — verify again';

  @override
  String get stargazerNetworkError => 'Couldn\'t reach GitHub right now. Please try again in a moment.';

  @override
  String get stargazerUnconfigured => 'GitHub sign-in isn\'t configured in this build.';

  @override
  String get stargazerForgedTitle => 'Your Gilded Star Medal is forged';

  @override
  String get stargazerForgedBody =>
      'Displayed permanently on About and in your Keepsake Box—and someone in the Companion Cabin has a thank-you waiting for you.';

  @override
  String get stargazerEngravedAccount => 'Engraved for';

  @override
  String get stargazerEngravedDate => 'Starred on';

  @override
  String get stargazerSwitchAccount => 'Switch GitHub account';

  @override
  String get iosSaveToFiles => 'Save to Files';

  @override
  String get iosFilesFolderHint => 'DSH Go folder in the Files app';

  @override
  String get iosSavingToFiles => 'Saving to Files…';

  @override
  String get iosCommandExportDescription => 'Export this chat’s full history as a ZIP to share or save to Files';

  @override
  String get iosEnableBanners => 'Turn on Banners in Settings if they don’t appear';

  @override
  String get iosNotificationSettingsFailed =>
      'Couldn’t open system settings. Turn on notifications in Settings → DSH Pocket → Notifications.';

  @override
  String get iosRemoteAlertsRequirement =>
      'Remote host alerts need the app open — iOS suspends remote connections shortly after leaving; local tasks keep running with background protection';

  @override
  String get iosVoiceSystemHint => 'Use the system’s speech recognition';

  @override
  String get iosVoiceAllowSystem => 'Allow speech recognition in Settings';

  @override
  String get iosPluginsPermissionLocalThirdParty =>
      'Runs with DSH\'s permissions: can read/write files, run commands, and read API keys outside the sandbox.\n\nThird-party; not reviewed by DSH.';

  @override
  String get iosPluginsPermissionLocalTrusted =>
      'Runs with DSH\'s permissions: can read/write files, run commands, and read API keys outside the sandbox.\n\nOnly install plugins you trust.';

  @override
  String get iosIconChanged => 'Icon changed';

  @override
  String get iosPhotosDenied => 'Couldn’t save. Photos access is off.';

  @override
  String get iosRelocationOriginUnavailable =>
      'Found older chats, but their original location is missing. Your data is safe, though they can\'t resume yet.';

  @override
  String get iosRelocationSessionIsolated =>
      'Some chats couldn\'t migrate and were set aside with their files and error info. Export them in Diagnostics to report.';

  @override
  String get iosAccessSubtitle => 'What each feature needs from iOS';

  @override
  String get iosLinuxTitle => 'Linux environment';

  @override
  String get iosLinuxIntro =>
      'After install and a local engine restart, regular commands run in Linux (add Python etc. with apk).\n\nSystem changes still need approval; app access stays limited to workspaces and temp files.';

  @override
  String get iosLinuxInstall => 'Install the Linux environment';

  @override
  String get iosLinuxDownloadSize => 'About 4 MB';

  @override
  String get iosLinuxDownloading => 'Downloading';

  @override
  String get iosLinuxVerifying => 'Checking';

  @override
  String get iosLinuxExtracting => 'Unpacking';

  @override
  String get iosLinuxFinishing => 'Finishing';

  @override
  String get iosLinuxSystem => 'System';

  @override
  String get iosLinuxStorage => 'Storage used';

  @override
  String get iosLinuxUninstall => 'Uninstall the Linux environment';

  @override
  String get iosLinuxUninstallBody =>
      'Deletes the Linux environment and everything installed in it. Workspace files stay safe.';

  @override
  String get iosLinuxUninstallConfirm => 'Uninstall';

  @override
  String get iosLinuxUninstalling => 'Uninstalling…';

  @override
  String get iosLinuxRestartEngine => 'Installed. Restart the engine on this phone for commands to use it.';

  @override
  String get iosLinuxErrorNetwork => 'The download didn\'t work. Check the connection and try again.';

  @override
  String get iosLinuxErrorDamaged => 'The download was incomplete and has been discarded. Try again.';

  @override
  String get iosLinuxErrorNoSpace => 'There isn\'t enough storage on this phone.';

  @override
  String get iosLinuxErrorInUse => 'The Linux environment is in use. Reopen the app to uninstall it.';

  @override
  String get iosLinuxErrorOther => 'That didn\'t finish. Try again.';

  @override
  String get iosLinuxState => 'Status';

  @override
  String get iosLinuxStatePaused => 'Paused';

  @override
  String get iosLinuxSuspendedBody =>
      'A Linux command was still running when the app last closed and may have caused a crash.\n\nLinux is paused to prevent repeat crashes (everything else works normally). Re-enable anytime.';

  @override
  String get iosLinuxResume => 'Turn Linux back on';

  @override
  String get iosLinuxResumed => 'Turned back on. Restart the local engine for commands to use it.';

  @override
  String get iosLinuxErrorBusy => 'Linux is still in use. Try again once the command stops, or reopen the app.';

  @override
  String get iosPhoneLinkTitle => 'On-device connection';

  @override
  String get iosPhoneLinkIntro =>
      'Reads the screen, taps, and types via this iPhone\'s developer services—no computer needed. Turn on Developer Mode and connect LocalDevVPN first.\n\nApprove each task once for up to 30 minutes; pause anytime.';

  @override
  String get iosPhoneLinkUnavailable => 'Needs iOS 17 or later.';

  @override
  String get iosPhoneLinkStepPairing => 'Import a pairing record';

  @override
  String get iosPhoneLinkPairingHint => 'A remote pairing file (.plist) made on a Mac or Windows computer';

  @override
  String get iosPhoneLinkPairingDevice => 'Kept on this phone';

  @override
  String get iosPhoneLinkPairingSession => 'This time only, cleared when the app quits';

  @override
  String get iosPhoneLinkPairingLocked => 'The saved record can be read once the phone is unlocked';

  @override
  String get iosPhoneLinkPairingUnreadable => 'The saved record can\'t be read. Import it again.';

  @override
  String get iosPhoneLinkImport => 'Import';

  @override
  String get iosPhoneLinkReplace => 'Replace';

  @override
  String get iosPhoneLinkLegacy => 'A pairing file from an earlier version was found';

  @override
  String get iosPhoneLinkLegacyHint =>
      'Moving it saves it the way you choose, then deletes the old file. It isn\'t used until then.';

  @override
  String get iosPhoneLinkMigrate => 'Move';

  @override
  String get iosPhoneLinkStepEnable => 'Turn on the developer connection';

  @override
  String get iosPhoneLinkEnableHint => 'Off by default. Turning it off stops any phone task at once.';

  @override
  String get iosPhoneLinkStepCheck => 'Check the connection';

  @override
  String get iosPhoneLinkCheckHint => 'Confirms the VPN, pairing and developer services all work';

  @override
  String get iosPhoneLinkCheck => 'Check';

  @override
  String get iosPhoneLinkChecked => 'The connection works';

  @override
  String get iosPhoneLinkReadOnly =>
      'Connected for screen reading and opening apps; tapping, scrolling and typing need XCTest enhancement';

  @override
  String get iosPhoneLinkErrorServices =>
      'Developer services don\'t support this CoreDevice connection (redownloading may not help if mounted).\n\nUse XCTest enhancement or take over manually.';

  @override
  String get iosPhoneLinkDdi => 'Developer disk image';

  @override
  String get iosPhoneLinkDdiHint =>
      'Needed for some features (~17 MB). Downloaded from the third-party DeveloperDiskImage mirror (not Apple), verified by fixed hash, then personalized for this iPhone by Apple.';

  @override
  String get iosPhoneLinkDdiPrepare => 'Prepare';

  @override
  String get iosPhoneLinkDdiMount => 'Mount';

  @override
  String get iosPhoneLinkDdiMounted => 'Mounted';

  @override
  String get iosPhoneLinkDdiMountedHint => 'Developer disk image is mounted on this iPhone.';

  @override
  String get iosPhoneLinkDdiCachedHint =>
      'Image cached on this phone. Connect LocalDevVPN and tap Mount to personalize and mount.';

  @override
  String get iosPhoneLinkDdiDownloadOnly => 'Download image cache first';

  @override
  String get iosPhoneLinkDdiDownloadOnlyHint =>
      'Doesn\'t need LocalDevVPN. Download while GitHub is reachable, then switch to LocalDevVPN to mount.';

  @override
  String get iosPhoneLinkDdiDownload => 'Download';

  @override
  String get iosPhoneLinkWorking => 'Working…';

  @override
  String iosPhoneLinkDownloading(String done, String total) {
    return 'Downloading $done of $total';
  }

  @override
  String get iosPhoneLinkClear => 'Clear the pairing record';

  @override
  String get iosPhoneLinkClearHint =>
      'Also turns the developer connection off. Copies on your computer or in Files are yours to delete.';

  @override
  String get iosPhoneLinkClearConfirm => 'Clear the pairing record?';

  @override
  String get iosPhoneLinkEnhanceTitle => 'Optional';

  @override
  String get iosPhoneLinkXctest => 'XCTest enhancement';

  @override
  String get iosPhoneLinkXctestHint =>
      'Needs PhoneRunner installed and signed separately to read UI elements; uses on-device connection when off.\n\nSome apps may require re-login or refuse.';

  @override
  String get iosPhoneLinkClipboardTitle => 'Restore your clipboard';

  @override
  String get iosPhoneLinkClipboardHint =>
      'Typing temporarily used the clipboard. Confirm the other app finished or cancelled pasting before restoring.';

  @override
  String get iosPhoneLinkClipboardRestore => 'Restore';

  @override
  String get iosPhoneLinkClipboardOverwrite => 'Restore anyway, replacing what is there now';

  @override
  String get iosPhoneLinkClipboardDiscard => 'Discard the saved clipboard';

  @override
  String get iosPhoneLinkErrorBusy =>
      'Another setup step is still running. Return to “On-device connection”, tap Cancel, confirm LocalDevVPN is connected, and check again.';

  @override
  String get iosPhoneLinkErrorForeground => 'Do this with the app open and the phone unlocked.';

  @override
  String get iosPhoneLinkErrorPairingInvalid => 'This file isn\'t a usable remote pairing record.';

  @override
  String get iosPhoneLinkErrorStorage => 'Save failed: “Kept on this phone” requires a device passcode.';

  @override
  String get iosPhoneLinkErrorPairingRequired => 'Import a pairing record first.';

  @override
  String get iosPhoneLinkErrorTunnel =>
      'Can\'t reach on-device services. Confirm LocalDevVPN is connected and Developer Mode is on, then check again.';

  @override
  String get iosSpeechCallEndNoRecognizer =>
      'No speech recognizer available: sign in to DeepSeek, add an API key, or set up another cloud recognizer.\n\nLocal voice model downloads aren\'t available on iOS yet.';

  @override
  String get iosSpeechCallEndNoRecognizerSignedIn =>
      'This connection can\'t use your signed-in account for call audio (e.g., via DSH Remote).\n\nAdd a DeepSeek API key or another cloud recognizer (local voice models aren\'t available on iOS yet).';

  @override
  String get iosPhoneLinkErrorPairingRejected =>
      'The phone didn\'t accept this pairing record. Make a new one and import it.';

  @override
  String get iosPhoneLinkErrorDdiNeeded => 'The developer disk image needs preparing first.';

  @override
  String get iosPhoneLinkErrorDdiDownload => 'The download didn\'t work. Check the network and try again.';

  @override
  String get iosPhoneLinkErrorDdiIntegrity => 'The downloaded image failed its check and was thrown away.';

  @override
  String get iosPhoneLinkErrorDdiUnsupported => 'There\'s no image for this phone\'s model or iOS version.';

  @override
  String get iosPhoneLinkErrorDdiMount => 'Mounting didn\'t work. An image already in use isn\'t replaced.';

  @override
  String get iosPhoneLinkErrorClipboardChanged => 'Something else was copied since, so it wasn\'t restored.';

  @override
  String get iosPhoneLinkFaulted => 'The last connection didn\'t confirm it closed';

  @override
  String get iosPhoneLinkFaultedHint =>
      'New connections are paused so two sessions never control the phone at once.\n\nThis clears once the previous session closes; if it stays stuck, force-quit and reopen the app.';

  @override
  String iosPhoneLinkErrorOther(String code) {
    return 'Didn\'t finish ($code).';
  }

  @override
  String get launchScreenTitle => 'Launch screen';

  @override
  String get launchDefault => 'Default';

  @override
  String get launchCustom => 'Custom';

  @override
  String get launchFit => 'Fit';

  @override
  String get launchFitFill => 'Fill';

  @override
  String get launchFitCenter => 'Center';

  @override
  String get launchFrame => 'Reposition';

  @override
  String get launchBackground => 'Background';

  @override
  String get launchBackdropAuto => 'Auto';

  @override
  String get launchBackdropEdge => 'From picture';

  @override
  String get launchBackdropWhite => 'White';

  @override
  String get launchBackdropBlack => 'Black';

  @override
  String get launchSound => 'Play sound';

  @override
  String get launchSoundHint => 'The video\'s own sound; quiet when your phone is on silent or vibrate';

  @override
  String get launchReplace => 'Replace picture or video';

  @override
  String get launchPreview => 'Preview';

  @override
  String get launchFooter =>
      'Pictures and animations up to 8 MB, videos up to 30 MB. Plays through once on a cold start; tap to skip.';

  @override
  String get launchChanged => 'Launch screen changed';

  @override
  String launchChangedSize(String size) {
    return 'Launch screen changed · $size';
  }

  @override
  String get launchTooLarge => 'The picture is over 8 MB';

  @override
  String get launchOverLimit => 'The file is over 30 MB';

  @override
  String get launchUnsupported => 'Use a PNG, JPEG, WebP, GIF or MP4';

  @override
  String get launchUnreadable => 'Couldn’t read this file';

  @override
  String get launchUnavailable => 'Couldn’t open your photos';

  @override
  String get launchBroken => 'Can’t be read';

  @override
  String get iconShortcutRow => 'Picture shortcut';

  @override
  String get iconShortcutRowSubtitle => 'Your own picture on the home screen';

  @override
  String get iconShortcutPick => 'Choose a picture';

  @override
  String get iconShortcutChange => 'Another picture';

  @override
  String get iconShortcutHint => 'Drag or pinch to fit';

  @override
  String get iconShortcutName => 'Name';

  @override
  String get iconShortcutAdd => 'Add to home screen';

  @override
  String get iconShortcutNote =>
      'Android doesn’t let an app use any picture as its icon, so this adds a separate shortcut that opens DSH Pocket. Some home screens put a small badge on its corner.';

  @override
  String get iconShortcutAdded => 'Added to your home screen';

  @override
  String get iconShortcutConfirm => 'Confirm in the dialog that appears';

  @override
  String get iconShortcutNoDialog => 'No dialog? Allow DSH Pocket to create home screen shortcuts in system settings.';

  @override
  String get iconShortcutSettings => 'Settings';

  @override
  String get iconShortcutUnsupported => 'This home screen doesn’t take shortcuts';

  @override
  String get iconShortcutFailed => 'Couldn’t add it. Try again later.';

  @override
  String get searchKwLaunchScreen => 'splash,startup,launch animation,opening screen,launch sound,launch video';

  @override
  String get searchKwIconShortcut => 'shortcut,custom icon,home screen picture';

  @override
  String get linuxTitle => 'Linux environment';

  @override
  String get linuxSubtitle => 'Run gh, Python, git and other command-line tools on this phone';

  @override
  String get linuxSwitch => 'Turn on Linux';

  @override
  String get linuxStatus => 'Status';

  @override
  String get linuxFirstHint =>
      'First start downloads a ~3.5 MB base system (1–2 min). After that, it starts in seconds.';

  @override
  String get linuxMemoryNote =>
      'Uses ~100 MB+ extra memory while on. Turning it off frees that memory, and you\'ll need to reopen the app to turn it back on.';

  @override
  String get linuxStateOn => 'On';

  @override
  String get linuxStateOff => 'Off';

  @override
  String get linuxStateInstalling => 'Getting ready';

  @override
  String get linuxStateStopping => 'Turning off';

  @override
  String get linuxStateFailed => 'Failed';

  @override
  String get linuxStateUnavailable => 'Unavailable';

  @override
  String get linuxStageDownload => 'Downloading the base system';

  @override
  String get linuxStageDisk => 'Preparing disks';

  @override
  String get linuxStageBoot => 'Starting';

  @override
  String get linuxStageTools => 'Installing tools';

  @override
  String get linuxEngineOffline => 'The on-device engine isn’t running. Start it, then turn Linux on.';

  @override
  String get linuxRequestFailed => 'Couldn’t reach the engine. Try again in a moment.';

  @override
  String get linuxRestartRequired => 'Linux has stopped. Reopen the app to turn it on again.';

  @override
  String get linuxReopenApp => 'Reopen app';

  @override
  String get linuxReopenFailed => 'Couldn\'t reopen the app. Quit it and open it again.';

  @override
  String linuxErrorWithCode(String code) {
    return 'Couldn’t turn on: $code';
  }

  @override
  String get linuxReinstall => 'Reinstall Linux';

  @override
  String get linuxReinstallHint => 'Deletes everything inside Linux; turning it on again installs it fresh';

  @override
  String get linuxReinstallAfterRestart =>
      'Linux has already run in this session. Quit and reopen the app to reinstall';

  @override
  String get linuxReinstallTitle => 'Reinstall Linux?';

  @override
  String get linuxReinstallBody =>
      'Clears everything inside Linux: installed software, Python packages, Linux-only files, and signed-in accounts (like gh). Chat workspace files stay safe.\n\nThe switch stays off; turning it on again downloads a fresh copy.';

  @override
  String linuxRetainedRefused(String code) {
    return 'Existing Linux data is no longer compatible (often after an app update) and won’t be overwritten automatically. Tap “Reinstall Linux” to clear it, then turn Linux on again. ($code)';
  }

  @override
  String get linuxReinstallRestart =>
      'Linux has already run in this session, so its files may still be in use. Quit and reopen the app, then tap “Reinstall Linux”.';

  @override
  String linuxReinstallFailed(String code) {
    return 'Couldn’t reinstall: $code';
  }

  @override
  String get linuxProxyTitle => 'Network proxy';

  @override
  String get linuxProxyFooter =>
      'Applies only to commands inside Linux. Gitee, Huawei Cloud and other mirrors in China always connect directly.';

  @override
  String get linuxProxyMode => 'Mode';

  @override
  String get linuxProxyInherit => 'Same as app';

  @override
  String get linuxProxyDirect => 'No proxy';

  @override
  String get linuxProxyManual => 'Manual';

  @override
  String get linuxProxyHttp => 'HTTP proxy';

  @override
  String get linuxProxyHttps => 'HTTPS proxy';

  @override
  String get linuxProxyNoProxy => 'Bypass for';

  @override
  String get linuxProxyUnset => 'Not set';

  @override
  String get linuxProxySameAsHttp => 'Same as HTTP';

  @override
  String get linuxProxyLoopbackNote => '127.0.0.1 means this phone, not your computer.';

  @override
  String get linuxProxyUrlInvalid =>
      'Enter an address starting with http:// or https://, such as http://127.0.0.1:7890';

  @override
  String get searchKwLinux => 'Linux,terminal,command line,virtual machine,gh,GitHub CLI,python,pip,proxy';

  @override
  String get liveThinking => 'Thinking';

  @override
  String get liveWorking => 'Working';

  @override
  String get liveJuggling => 'Subagents at work';

  @override
  String get liveSweeping => 'Compacting the context';

  @override
  String liveRunsCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count chats running',
      one: '1 chat running',
    );
    return '$_temp0';
  }

  @override
  String get liveChipThinking => 'Thinking';

  @override
  String get liveChipWorking => 'Working';

  @override
  String get liveChipJuggling => 'Helpers';

  @override
  String get liveChipSweeping => 'Tidying';

  @override
  String get liveChipApproval => 'Approve';

  @override
  String get liveChipQuestion => 'Reply';

  @override
  String get liveChipDone => 'Done';

  @override
  String get liveChipFailed => 'Failed';

  @override
  String get liveFocusChipThinking => 'Think';

  @override
  String get liveFocusChipWorking => 'Work';

  @override
  String get liveFocusChipJuggling => 'Help';

  @override
  String get liveFocusChipSweeping => 'Tidy';

  @override
  String get liveFocusChipApproval => 'Wait';

  @override
  String get liveFocusChipQuestion => 'Ask';

  @override
  String get liveFocusChipDone => 'Done';

  @override
  String get liveFocusChipFailed => 'Fail';

  @override
  String get liveApprove => 'Allow';

  @override
  String get liveDecline => 'Deny';

  @override
  String get livePublicRunning => 'DSH is working';

  @override
  String get livePublicWaiting => 'DSH is waiting for you';

  @override
  String get livePublicDone => 'DSH is done';

  @override
  String get livePublicFailed => 'DSH ran into an error';

  @override
  String get liveSettingsTitle => 'Live activity';

  @override
  String get liveSettingsSwitch => 'Show live activity';

  @override
  String get liveSettingsSubtitle =>
      'Show progress in the status bar, lock screen, or island while DSH works, waits on you, or controls the phone';

  @override
  String get liveSettingsFooter =>
      'Uses Android 16 Live Updates and HyperOS Focus: supported on Pixel, OPPO/OnePlus/realme ColorOS 16 (Fluid Cloud), Honor MagicOS 10 (Magic Capsule), Xiaomi/Redmi HyperOS 3.1+ (Super Island) & Focus, Samsung One UI 8+ (Now Bar), and global vivo OriginOS 6.';

  @override
  String get liveUnsupported => 'Not supported on this system';

  @override
  String get liveBlockedTitle => 'Live Activities are off';

  @override
  String get liveBlockedText =>
      'Enable Live Activities for DSH Pocket in system settings (called “Live Alerts” on some phones).';

  @override
  String get liveBlockedTextXiaomi =>
      'Enable Live Activities or Focus Notifications (Super Island) for DSH Pocket in system settings.';

  @override
  String get liveBlockedTextOppo => 'Enable Live Alerts (Fluid Cloud) for DSH Pocket in system settings.';

  @override
  String get liveBlockedTextHonor => 'Enable Magic Capsule (Live Activities) for DSH Pocket in system settings.';

  @override
  String get liveBlockedTextSamsung => 'Enable Live notifications (Now Bar) for DSH Pocket in system settings.';

  @override
  String get liveChannelBlockedTitle => 'Live activity channel is off or muted';

  @override
  String get liveChannelBlockedText =>
      'Enable the “Live activity” channel in system notification settings and set importance to Default or higher.';

  @override
  String get liveFocusBlockedTitle => 'HyperOS Focus Notifications are off';

  @override
  String get liveFocusBlockedText =>
      'Enable Focus Notifications or Super Island for DSH Pocket in system notification settings.';

  @override
  String get liveDiagBackendAndroid16 => 'Android 16 Live Updates';

  @override
  String get liveDiagBackendFocus => 'HyperOS Focus';

  @override
  String get liveDiagBackendBoth => 'Android 16 Live Updates + HyperOS Focus';

  @override
  String get liveDiagBackendIos => 'ActivityKit Dynamic Island';

  @override
  String get liveDiagBackendNone => 'No system live activity backend';

  @override
  String get liveDiagAllowed => 'Ready';

  @override
  String get liveDiagChannelMuted => 'Channel off or muted';

  @override
  String get liveDiagPermissionOff => 'Permission off';

  @override
  String get liveDiagFocusOff => 'Focus off';

  @override
  String get liveStop => 'Stop';

  @override
  String get liveStale => 'Not updating · open the app';

  @override
  String get liveIosSubtitle => 'Show your pet, progress, and timer on the Dynamic Island and lock screen';

  @override
  String get liveIosFooter =>
      'Requires iOS 16.2+ (Dynamic Island or lock screen; titles stay hidden on lock screen). iOS 17+ lets you stop a turn from the card; suspended apps show “Not updating”.';

  @override
  String get liveIosUnsupported => 'Needs iOS 16.2 or later';

  @override
  String get liveIosBlockedText => 'Turn on Live Activities in Settings → DSH Go';

  @override
  String get liveStepReply => 'Writing';

  @override
  String get liveStepStop => 'Ending';

  @override
  String get liveStepRetry => 'Retry';

  @override
  String get liveStepConnect => 'Pending';

  @override
  String get liveStepRead => 'Reading';

  @override
  String get liveStepSearch => 'Search';

  @override
  String get liveStepEdit => 'Editing';

  @override
  String get liveStepShell => 'Shell';

  @override
  String get liveStepPlan => 'Plan';

  @override
  String get liveStepTool => 'Tool';

  @override
  String get localeTitle => 'Language';

  @override
  String get localeSystem => 'System';

  @override
  String get localeZh => '简体中文';

  @override
  String get localeEn => 'English';

  @override
  String get localeJa => '日本語';

  @override
  String get localeRu => 'Русский';

  @override
  String get localeEs => 'Español';

  @override
  String get localeKo => '한국어';

  @override
  String get localEnvChooseTitle => 'Where should DSH run?';

  @override
  String get localEnvChooseMessage => 'You can change this later in Settings';

  @override
  String localEnvThisPhoneDetail(int storage, int memory) {
    return '$storage MB storage · $memory MB memory';
  }

  @override
  String localEnvThisPhoneDetailShort(int memory) {
    return '$memory MB memory while running';
  }

  @override
  String localEnvLowStorage(int needed) {
    return 'Needs about $needed MB free';
  }

  @override
  String get localEnvRemoteDetail => 'Use DSH on your computer or server';

  @override
  String get localEnvUnavailable => 'DSH can\'t run on this device yet';

  @override
  String get localEnvUnsupported => 'Not supported';

  @override
  String get localEnvRecommended => 'Recommended';

  @override
  String get localEnvInstallTitle => 'Install on this phone';

  @override
  String get localEnvInstallMessage => 'Run DSH right on this phone';

  @override
  String localEnvFactStorage(int storage) {
    return 'About $storage MB of storage';
  }

  @override
  String localEnvFactMemory(int memory) {
    return 'About $memory MB of memory while running';
  }

  @override
  String get localEnvUseRemote => 'Use a remote host instead';

  @override
  String get localEnvNotInstalled => 'Not installed on this phone';

  @override
  String get localEnvUninstall => 'Uninstall runtime';

  @override
  String get localEnvUninstallHint => 'Free up storage';

  @override
  String get localEnvUninstallTitle => 'Uninstall the runtime?';

  @override
  String get localEnvUninstallBody =>
      'Chats, workspaces, plugins, settings, interface settings and skills on this phone will be deleted.';

  @override
  String get localEnvUninstallConfirm => 'Uninstall';

  @override
  String get localEnvUninstallFailed => 'Couldn’t uninstall. Try again.';

  @override
  String get localEnvPhoneNeedsRuntime => 'Available after installing on this phone';

  @override
  String get localEnvSignInNeedsRuntime => 'Needs DSH on this phone';

  @override
  String get localEnvSignInInstallFirst => 'Install it to sign in';

  @override
  String get engineStartReopensApp =>
      'The engine starts once each time the app opens, so starting it again reopens the app.';

  @override
  String get engineReopenFailed => 'The engine needs the app reopened before it can start again. Please reopen it.';

  @override
  String get engineCapShell => 'Command line';

  @override
  String engineCapShellBuiltin(int count) {
    return '$count built-in commands';
  }

  @override
  String get engineCapShellSystem => 'System';

  @override
  String get engineCapNodeScripts => 'Node scripts';

  @override
  String get engineCapMarket => 'Market plugins';

  @override
  String get engineCapBackground => 'In the background';

  @override
  String get engineCapMayFreeze => 'May be paused by the system';

  @override
  String get engineCapKeepsRunning => 'Keeps running';

  @override
  String get engineCapYes => 'Available';

  @override
  String get engineCapNone => 'Unavailable';

  @override
  String get marketInstallRefused => 'This engine can\'t install market plugins';

  @override
  String get localEnvChooseUseTitle => 'How will you use dsh-Go?';

  @override
  String get localEnvTavernTitle => 'Chat with characters';

  @override
  String get localEnvTavernDetail => 'Bring DeepSeek chats over here too · nothing to install';

  @override
  String get marketDisclaimerTitle => 'Plugin marketplace risks and disclaimer';

  @override
  String get marketDisclaimerBody =>
      'Third-party plugins are submitted and maintained by their developers. Being listed or passing automated checks is not an official DSH Go endorsement or a guarantee of security, privacy, or compatibility. External links, promotions, and paid services within plugins are not official DSH Go services.\n\nPlugins may connect to the internet, load remote content, or read, change, and transmit data within the permissions they run with. Before installing or updating, check the developer, source, permissions, and privacy information. Do not share passwords, API keys, or other sensitive information with untrusted plugins, or sign in or pay through unfamiliar links.\n\nThird-party developers are responsible for their plugins and services as required by law. This disclaimer does not limit your legal rights or exclude any liability DSH Go has under applicable law. If something looks wrong, disable the plugin and report its name, version, and what happened through the project’s feedback channels. Do not include keys or unredacted logs.';

  @override
  String get marketDisclaimerLeave => 'Not now';

  @override
  String get marketDisclaimerAccept => 'I’ve read this. Continue';

  @override
  String get marketSectionOfficial => 'Official';

  @override
  String get marketSectionAdapted => 'Made for DSH Go';

  @override
  String get marketSectionAll => 'All';

  @override
  String get marketSectionLoading => 'Loading…';

  @override
  String get marketSectionFailed => 'The official catalogue didn\'t load';

  @override
  String get marketSectionEmpty => 'None yet';

  @override
  String get marketTierOfficial => 'Official';

  @override
  String get marketTierAdapted => 'Made for DSH Go';

  @override
  String get marketRiskMedium => 'Medium risk';

  @override
  String get marketRiskHigh => 'High risk';

  @override
  String get marketFlagInstallScripts => 'Runs install scripts';

  @override
  String get marketFlagInstallScriptsBody =>
      'Runs the package\'s own scripts while installing (preinstall, install or postinstall)';

  @override
  String get marketFlagNativeCode => 'Native code';

  @override
  String get marketFlagNativeCodeBody =>
      'Contains compiled native code (.node, binding.gyp or binaries) that can\'t be read as source';

  @override
  String get marketFlagShell => 'Runs commands';

  @override
  String get marketFlagShellBody => 'Its code runs system commands (child_process)';

  @override
  String get marketFlagNetwork => 'Network access';

  @override
  String get marketFlagNetworkBody => 'Its code makes network requests (fetch, http, WebSocket)';

  @override
  String get marketFlagFilesystem => 'Writes outside the workspace';

  @override
  String get marketFlagFilesystemBody => 'Writes to paths outside the workspace';

  @override
  String get marketFlagObfuscated => 'Hard to review';

  @override
  String get marketFlagObfuscatedBody => 'Has large minified or obfuscated files; hard to tell what they do';

  @override
  String get marketFlagNotAdapted => 'Not made for DSH Go';

  @override
  String get marketFlagNotAdaptedBody => 'Declares no DSH Go native protocol, so it has no native screens in the app';

  @override
  String get marketFlagOtherBody => 'Another trait the automatic checks reported';

  @override
  String get marketChecksTitle => 'Automatic checks';

  @override
  String get marketChecksClean => 'No risky traits found';

  @override
  String get marketChecksNote => 'Traits the automatic checks found; they don\'t mean the plugin is malicious';

  @override
  String marketCheckedOn(String date) {
    return 'Checked $date';
  }

  @override
  String marketScreenshot(int index) {
    return 'Screenshot $index';
  }

  @override
  String marketRiskConfirmTitle(String name) {
    return '$name has risky traits';
  }

  @override
  String get marketRiskConfirmAction => 'Install anyway';

  @override
  String get marketPinnedVersion => 'Pinned version';

  @override
  String get marketRequiresApp => 'Requires DSH Go';

  @override
  String marketNeedsApp(String version) {
    return 'Needs DSH Go $version or later';
  }

  @override
  String get marketUpdateAvailable => 'Update available';

  @override
  String get marketBlockedTitle => 'This version was withdrawn';

  @override
  String marketBlockedMessage(String version) {
    return 'The installed $version was withdrawn from the plugin market. Uninstalling it is recommended.';
  }

  @override
  String get marketBlockedRow => 'Withdrawn version: uninstall recommended';

  @override
  String get marketBlockedBadge => 'Withdrawn';

  @override
  String get marketVerifying => 'Checking the version…';

  @override
  String get marketMismatchTitle => 'Version check failed';

  @override
  String marketMismatchMessage(String version) {
    return '$version on npm isn\'t the package the plugin market checked. Nothing was installed.';
  }

  @override
  String get marketSubmit => 'Submit a plugin';

  @override
  String get marketSubmitHint => 'On GitHub; listed once the automatic checks pass';

  @override
  String marketLinkNotFound(String name) {
    return '$name isn\'t in the plugin market';
  }

  @override
  String get marketVerificationUnavailableTitle => 'Could not verify the version';

  @override
  String get marketVerificationUnavailableBody =>
      'npm did not return integrity information. Installation has not started. Check your connection and try again.';

  @override
  String marketCombinedCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count plugins', one: '1 plugin');
    return '$_temp0';
  }

  @override
  String get marketViewOfficial => 'DSH Go Market';

  @override
  String get marketViewCommunity => 'Community';

  @override
  String get marketAllCategories => 'All categories';

  @override
  String get marketResetFilters => 'Reset filters';

  @override
  String get marketNoFilteredPlugins => 'No matching plugins';

  @override
  String get marketSourcePro => 'DSH Market Pro';

  @override
  String get marketSourceDshfind => 'dshfind';

  @override
  String get marketSwitchSource => 'Switch source';

  @override
  String get marketSourceNotePro =>
      'Third-party community directory maintained by Bruce Van (MIT). Not an official DSH Go service; listing is not a security review.';

  @override
  String get marketSourceNoteDshfind =>
      'Third-party community directory from dshfind. Not an official DSH Go service; listing is not a security review.';

  @override
  String get marketOfficialEmpty => 'No plugins in the official market yet';

  @override
  String get marketTagsTitle => 'Tags';

  @override
  String get marketFeaturesTitle => 'DSH Go features';

  @override
  String get marketFeatureNativeSlots => 'Native slots';

  @override
  String get marketFeatureNativeCards => 'Native cards';

  @override
  String get marketFeatureMedia => 'Media generation';

  @override
  String get marketFeatureSettingsPage => 'Native settings';

  @override
  String get marketGitBadge => 'Git';

  @override
  String get marketGitInstallNote => 'This plugin installs from a Git repository and requires access to GitHub.';

  @override
  String get marketSortLabel => 'Sort';

  @override
  String get marketSortDefault => 'Default';

  @override
  String get marketSortTrending => 'Trending';

  @override
  String get marketSortDownloads => 'Most installed';

  @override
  String get marketSortLikes => 'Most liked';

  @override
  String get marketSortNewest => 'Newest';

  @override
  String get marketStatsDownloads => 'Installs';

  @override
  String get marketStatsLikes => 'Likes';

  @override
  String get marketLikeAction => 'Like';

  @override
  String get marketLikedAction => 'Liked';

  @override
  String get marketLikeRateLimited => 'Too many requests. Try again shortly.';

  @override
  String get marketLikeFailed => 'Couldn\'t save. Try again later.';

  @override
  String get marketReactionsTitle => 'Community impressions';

  @override
  String get marketReactionsHint => 'Pick up to 2';

  @override
  String get marketReactionsLimitNotice => 'You can choose up to 2 tags';

  @override
  String get marketReactionStable => 'Reliable';

  @override
  String get marketReactionAdapted => 'Well adapted';

  @override
  String get marketReactionUseful => 'Useful';

  @override
  String get marketReactionCute => 'Great look';

  @override
  String get marketReactionPolished => 'Polished';

  @override
  String get marketReactionFun => 'Fun';

  @override
  String get mcpAddTitle => 'Add MCP server';

  @override
  String get mcpImport => 'Import from Codex / Claude Code';

  @override
  String get mcpOff => 'Off';

  @override
  String get mcpUnrecognized => 'Unrecognized entry; edit it on the host';

  @override
  String get mcpNotEditable => 'A connector provides this server, so it can’t be edited here';

  @override
  String get mcpEnableFailed => 'Couldn’t switch on the Connectors plugin';

  @override
  String get mcpUnsupported => 'This host’s DSH can’t manage MCP servers here';

  @override
  String get mcpChangedElsewhere => 'This server was just changed elsewhere. Close it and open it again';

  @override
  String get mcpConflict => 'The server list just changed. Try again';

  @override
  String get mcpSignIn => 'Sign-in';

  @override
  String get mcpNameHint => 'Letters, digits, - or _, up to 32 characters';

  @override
  String get mcpNameFixed => 'The name can’t change after saving';

  @override
  String get mcpNameRequired => 'Enter a name';

  @override
  String get mcpTransport => 'Connection';

  @override
  String get mcpTransportHttp => 'Remote URL';

  @override
  String get mcpTransportStdio => 'Local command';

  @override
  String get mcpCommandHelp => 'The command runs on the host with your permissions, outside the sandbox';

  @override
  String get mcpUrl => 'URL';

  @override
  String get mcpUrlRequired => 'Enter the server URL';

  @override
  String get mcpHeaders => 'Headers';

  @override
  String get mcpHeaderAdd => 'Add header';

  @override
  String get mcpCommand => 'Command';

  @override
  String get mcpCommandRequired => 'Enter a command';

  @override
  String mcpArg(int index) {
    return 'Argument $index';
  }

  @override
  String get mcpArgAdd => 'Add argument';

  @override
  String get mcpEnv => 'Environment variables';

  @override
  String get mcpEnvAdd => 'Add variable';

  @override
  String get mcpCwd => 'Working directory';

  @override
  String get mcpCwdHint => 'Blank: the host’s default';

  @override
  String get mcpRowValue => 'Value';

  @override
  String get mcpRowSecret => 'Secret';

  @override
  String get mcpRowSecretHelp => 'Values marked secret go to the host’s credentials; the config keeps only a reference';

  @override
  String get mcpSecretKept => 'Saved. Leave blank to keep it';

  @override
  String get mcpAuth => 'Authentication';

  @override
  String get mcpAuthNone => 'None';

  @override
  String get mcpAuthToken => 'Token';

  @override
  String get mcpToken => 'Bearer token';

  @override
  String get mcpTokenRequired => 'Enter a token';

  @override
  String get mcpClientId => 'Client ID (optional)';

  @override
  String get mcpScope => 'Scope (optional)';

  @override
  String get mcpOAuthHelp => 'Once it’s saved and on, sign in right on this page';

  @override
  String get mcpInheritedNote => 'A plugin adds this server: it can be edited or switched off, not deleted';

  @override
  String get mcpDelete => 'Delete server';

  @override
  String mcpDeleteTitle(String name) {
    return 'Delete “$name”?';
  }

  @override
  String get mcpDeleteBody => 'Its stored secrets and OAuth grant go with it';

  @override
  String get mcpProblemNameInvalid => 'Use letters, digits, - and _ only, up to 32 characters';

  @override
  String get mcpProblemNameTaken => 'A server with this name already exists (case, - and _ don’t count)';

  @override
  String get mcpProblemUrlInvalid => 'The URL must start with http:// or https://';

  @override
  String get mcpProblemRowKeyMissing => 'Every row needs a name';

  @override
  String get mcpProblemRowKeyReserved => 'A row can’t be named __jsExpr';

  @override
  String get mcpProblemRowKeyDuplicate => 'Two rows share a name (case, - and _ don’t count)';

  @override
  String get mcpProblemRowSecretMissing => 'A row marked secret needs a value';

  @override
  String get mcpProblemAuthorizationHeader => 'With a token or OAuth, leave out the Authorization header';

  @override
  String get mcpProblemNameOAuth =>
      'With OAuth, the name uses lowercase letters, digits and - and starts with a letter';

  @override
  String get mcpImportTitle => 'Import MCP servers';

  @override
  String get mcpImportNote =>
      'Only the name and the URL or command come along; set headers, tokens, OAuth and environment variables on the server afterwards';

  @override
  String mcpImportMissing(String path) {
    return 'No file at $path';
  }

  @override
  String mcpImportUnreadable(String path) {
    return 'Couldn’t read $path';
  }

  @override
  String get mcpImportEmpty => 'It holds no MCP servers';

  @override
  String mcpImportAction(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Import $count',
      one: 'Import 1',
      zero: 'Import',
    );
    return '$_temp0';
  }

  @override
  String mcpImportDone(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Imported $count servers',
      one: 'Imported 1 server',
    );
    return '$_temp0';
  }

  @override
  String get mcpImportDisabled => 'Off in its source';

  @override
  String mcpImportProject(String project) {
    return 'Project $project only';
  }

  @override
  String get mcpImportImported => 'Imported';

  @override
  String get mcpImportSkipped => 'Not imported: it changed after it was read';

  @override
  String mcpImportFailedItem(String message) {
    return 'Not finished: $message';
  }

  @override
  String get mcpBlockedAppEntry => 'The Codex app provides it, and it runs only in Codex';

  @override
  String get mcpBlockedTemplate => 'It holds a \${…} expression DSH can’t keep';

  @override
  String get mcpBlockedDirectory => 'Its project folder no longer exists';

  @override
  String mcpBlockedTransport(String detail) {
    return 'The $detail connection type isn’t supported';
  }

  @override
  String mcpBlockedEnvironment(String detail) {
    return 'It runs in the Codex environment $detail, not on this host';
  }

  @override
  String mcpBlockedEntry(String detail) {
    return 'The $detail setting is missing or unusable';
  }

  @override
  String mcpBlockedNameTaken(String detail) {
    return 'Its name clashes with the server “$detail”';
  }

  @override
  String get mcpBlockedDraft => 'DSH doesn’t accept this configuration:';

  @override
  String get connectorsOfficial => 'Official connectors';

  @override
  String get connectorFeishu => 'Feishu';

  @override
  String get connectorWecom => 'WeCom';

  @override
  String get connectorDingtalk => 'DingTalk';

  @override
  String get connectorTencentMeeting => 'Tencent Meeting';

  @override
  String get connectorTencentDocs => 'Tencent Docs';

  @override
  String get connectorFeishuHint => 'Use Feishu documents, messages and other authorized features in conversations';

  @override
  String get connectorWecomHint => 'Use WeCom docs, calendar, meetings, to-dos and messages in conversations';

  @override
  String get connectorDingtalkHint =>
      'Use DingTalk calendar, to-dos, docs, AI tables, group chats and contacts in conversations';

  @override
  String get connectorTencentMeetingHint =>
      'Use Tencent Meeting meetings, recordings, minutes and reports in conversations';

  @override
  String get connectorNotionHint => 'Use Notion pages, databases and other authorized content in conversations';

  @override
  String get connectorTencentDocsHint => 'Use the Tencent Docs content you can access in conversations';

  @override
  String get connectorLinearHint => 'Use Linear issues, projects and comments in conversations';

  @override
  String connectorStillRemoving(String title) {
    return '$title is still being removed. Install it once that finishes';
  }

  @override
  String get mcpHostAdd => 'Add to host settings';

  @override
  String get mcpHostAddHint => 'Set how tools load, timeouts and reconnecting';

  @override
  String get mcpHostHint => 'An MCP server written in the host\'s settings. Changes apply at once.';

  @override
  String get mcpHostPlainValues =>
      'Headers and environment variables are stored as is in the host settings, not in the credential store. For tokens, use Add MCP server.';

  @override
  String get mcpHeaderLines => 'One per line, Name: value';

  @override
  String get mcpArgs => 'Arguments';

  @override
  String get mcpArgLines => 'One argument per line';

  @override
  String get mcpEnvLines => 'One per line, NAME=value';

  @override
  String get mcpToolLoading => 'Tool loading';

  @override
  String get mcpToolLoadingEager => 'All at start';

  @override
  String get mcpToolLoadingOnDemand => 'When needed';

  @override
  String get mcpToolLoadingHint =>
      'For servers with many tools, load them when needed: the model sees a catalog first and fetches a tool when it uses it.';

  @override
  String get mcpTimeouts => 'Timeouts (seconds)';

  @override
  String get mcpDefaultsHint => 'Leave a field empty to use the value shown faintly in it.';

  @override
  String get mcpTimeoutToolCall => 'Each tool call';

  @override
  String get mcpTimeoutStartup => 'Startup';

  @override
  String get mcpTimeoutClose => 'Shutdown';

  @override
  String get mcpReconnect => 'Reconnecting';

  @override
  String get mcpReconnectOn => 'Reconnect when the connection drops';

  @override
  String get mcpReconnectAttempts => 'Most attempts';

  @override
  String get mcpReconnectFirst => 'First wait (seconds)';

  @override
  String get mcpReconnectLongest => 'Longest wait (seconds)';

  @override
  String get mcpUseOAuth => 'Sign in with OAuth';

  @override
  String get mcpHostOAuthHelp =>
      'Only the OAuth options are set here. To sign in from the app, add the server with Add MCP server';

  @override
  String get mcpOAuthRequestTimeout => 'Request timeout (seconds)';

  @override
  String get mcpOAuthWait => 'Authorization wait (seconds)';

  @override
  String get mcpOpenAuthorization => 'Open the authorization page';

  @override
  String get mcpHostInherited =>
      'This server comes from the host\'s defaults: it can be changed or switched off, not deleted';

  @override
  String get mcpHostDeleteBody => 'It is removed from the host settings. A saved OAuth authorization stays';

  @override
  String get mcpWholeNumber => 'Attempts must be a whole number above 0';

  @override
  String get mcpPositiveSeconds => 'Times must be seconds above 0';

  @override
  String get mcpSecondsTooLong => 'That is too long: about 24 days at most';

  @override
  String get mcpAdvanced => 'Advanced';

  @override
  String get mcpAdvancedHint => 'How tools load, timeouts and reconnecting';

  @override
  String get mcpAdvancedUnavailable =>
      'These can\'t be changed now: the server isn\'t running, or this host doesn\'t support it yet.';

  @override
  String get mcpAdvancedReadOnly => 'On this host these can only be viewed, not changed from the app.';

  @override
  String get mcpReconnectOrder => 'The first wait can\'t be longer than the longest wait';

  @override
  String get mediaGenerateTile => 'Create';

  @override
  String get mediaAiGenerated => 'AI-generated';

  @override
  String mediaCostEstimate(String amount) {
    return 'About $amount';
  }

  @override
  String mediaSavedCount(int count) {
    return 'Saved $count to Photos';
  }

  @override
  String get mediaRegenerate => 'Regenerate';

  @override
  String get mediaCopyPrompt => 'Copy prompt';

  @override
  String get mediaFileGone => 'File is gone';

  @override
  String get mediaKindImage => 'Image';

  @override
  String get mediaKindVideo => 'Video';

  @override
  String get mediaTitleImage => 'New image';

  @override
  String get mediaTitleVideo => 'New video';

  @override
  String get mediaOpenElsewhere => 'Open in another app';

  @override
  String get mediaShowInFiles => 'Show in files';

  @override
  String get mediaGenerating => 'Generating';

  @override
  String mediaGeneratingProgress(String progress) {
    return 'Generating · $progress';
  }

  @override
  String get mediaCancelled => 'Cancelled';

  @override
  String get mediaNotGenerated => 'Not created';

  @override
  String mediaPartial(int done, int total) {
    return '$done of $total';
  }

  @override
  String mediaCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count images', one: '1 image');
    return '$_temp0';
  }

  @override
  String mediaSeconds(int seconds) {
    return '$seconds s';
  }

  @override
  String mediaImageOf(int index, int count) {
    return 'Image $index of $count';
  }

  @override
  String mediaPageOf(int index, int count) {
    return '$index / $count';
  }

  @override
  String get mediaErrorPolicyInput => 'The description didn\'t pass content review';

  @override
  String get mediaErrorPolicyOutput => 'The result didn\'t pass content review';

  @override
  String get mediaErrorAuth => 'Service not authorized';

  @override
  String get mediaErrorBalance => 'Insufficient balance';

  @override
  String get mediaErrorQuota => 'Today\'s limit is used up';

  @override
  String get mediaErrorUnavailable => 'Service unavailable for now';

  @override
  String get mediaErrorExpired => 'The result expired';

  @override
  String get mediaErrorGeneric => 'Couldn\'t create it';

  @override
  String get mediaVary => 'Vary';

  @override
  String get mediaEdit => 'Edit';

  @override
  String get mediaRevise => 'Revise';

  @override
  String get mediaUpscale => 'Upscale';

  @override
  String get mediaMakeVideo => 'Make a video';

  @override
  String get mediaDetailModel => 'Model';

  @override
  String get mediaDetailSize => 'Size';

  @override
  String get mediaDetailCost => 'Cost';

  @override
  String get mediaDetailProvenance => 'Provenance';

  @override
  String get mediaDetailFile => 'File';

  @override
  String mediaOriginalPrompt(String text) {
    return 'Original: $text';
  }

  @override
  String get mediaProvenanceC2pa => 'C2PA';

  @override
  String get mediaProvenanceImplicit => 'Embedded';

  @override
  String get mediaProvenanceVisible => 'Visible mark';

  @override
  String get mediaModeExit => 'Leave create mode';

  @override
  String mediaModeLabel(String summary) {
    return 'Create settings: $summary';
  }

  @override
  String get mediaParamModel => 'Model';

  @override
  String get mediaParamAspect => 'Aspect';

  @override
  String get mediaParamCount => 'Number';

  @override
  String get mediaParamQuality => 'Quality';

  @override
  String get mediaParamDuration => 'Length';

  @override
  String get mediaQualityAuto => 'Auto';

  @override
  String get mediaQualityStandard => 'Standard';

  @override
  String get mediaQualityHigh => 'HD';

  @override
  String get mediaQuality4k => '4K';

  @override
  String get mediaQualityLevelLow => 'Low';

  @override
  String get mediaQualityLevelMedium => 'Medium';

  @override
  String get mediaQualityLevelHigh => 'High';

  @override
  String get mediaModelPick => 'Choose';

  @override
  String get mediaPickModelFirst => 'Choose a model first';

  @override
  String mediaPricePerImage(String price) {
    return '$price / image';
  }

  @override
  String mediaPricePerSecond(String price) {
    return '$price / s';
  }

  @override
  String get mediaManageModels => 'Manage';

  @override
  String get mediaHintImage => 'Describe the picture…';

  @override
  String get mediaHintVideo => 'Describe the scene and the shot…';

  @override
  String get mediaHintEdit => 'How should it change…';

  @override
  String get mediaFirstFrame => 'First';

  @override
  String get mediaLastFrame => 'Last';

  @override
  String get mediaNoLastFrame => 'This model takes no last frame';

  @override
  String get mediaNoRefs => 'This model takes no reference images';

  @override
  String mediaRefLimit(int count) {
    return 'Up to $count reference images';
  }

  @override
  String get mediaNoDescription => 'Describe it first';

  @override
  String get mediaDescriptionTooLong => 'Too long to generate. Shorten the description';

  @override
  String get mediaInstallTitle => 'Images and video';

  @override
  String get mediaInstallBody => 'This host has no image and video plugin yet';

  @override
  String get mediaInstallAction => 'Install on this host';

  @override
  String get mediaUnavailableTitle => 'Generation mode unavailable';

  @override
  String get mediaUnavailableBody =>
      'The image and video plugin on this host isn\'t compatible. You can still describe what you want in chat.';

  @override
  String get mediaUnavailableAction => 'Manage plugins';

  @override
  String get mediaSettingsTitle => 'Images and video';

  @override
  String get searchKwMediaGeneration =>
      'image generation,text to image,video generation,AI art,generate images,generate video';

  @override
  String get mediaSettingsDefaults => 'Defaults';

  @override
  String get mediaSettingsLegacyDefault => 'Older general default';

  @override
  String get mediaSettingsLegacyDefaultHint => 'The 0.2.x setting; used when a kind has no default of its own';

  @override
  String get mediaSettingsLegacyDefaultStale => 'Its service is unavailable; clear it so generation does not fail';

  @override
  String get mediaSettingsLegacyDefaultClear => 'Clear the older general default';

  @override
  String get mediaSettingsDefaultModel => 'Default model';

  @override
  String get mediaSettingsDefaultFooterLegacy =>
      'An older plugin has one default model; update it to set images and video separately.';

  @override
  String get mediaSettingsDefaultsFooter =>
      'Choose a default model for images and for video; leave it on Auto to use the first available one.';

  @override
  String get mediaSettingsNoVideoModels => 'This host\'s catalogue has no video models yet';

  @override
  String get mediaSettingsServices => 'Services';

  @override
  String get mediaSettingsAddService => 'Add service';

  @override
  String get mediaSettingsAddServiceHint =>
      'Start from a provider preset; endpoint, protocol and models come filled in';

  @override
  String mediaSettingsServiceLimit(int count) {
    return 'Up to $count services';
  }

  @override
  String get mediaSettingsNoServices => 'No services yet. Add a provider to start making images or video.';

  @override
  String get mediaSettingsNoModels => 'No models selected';

  @override
  String get mediaSettingsKeyMissing => 'No API key';

  @override
  String get mediaSettingsCatalogMissing =>
      'The plugin on this host offers no model catalogue. Existing services can still be edited, but nothing can be added and no default chosen yet.';

  @override
  String get mediaSettingsCatalogBroken =>
      'The model catalogue can\'t be read (it may be an incompatible version). Existing services can still be edited, but nothing can be added and no default chosen yet.';

  @override
  String get mediaSettingsCatalogEmpty =>
      'The model catalogue has no models yet. Existing services can still be edited, but nothing can be added and no default chosen yet.';

  @override
  String get mediaSettingsNoPresets => 'There are no services to add from this catalogue yet.';

  @override
  String get mediaSettingsLimits => 'Request limits';

  @override
  String get mediaSettingsLimitsHint => 'Caps images and bytes per request; defaults are the plugin hard limits';

  @override
  String get mediaSettingsMaxImages => 'Images per request';

  @override
  String get mediaSettingsMaxImageBytes => 'Max bytes per original';

  @override
  String get mediaSettingsMaxResponseBytes => 'Max provider response bytes';

  @override
  String get mediaSettingsMaxTotalImageBytes => 'Max image bytes per request';

  @override
  String get mediaSettingsMaxVideoBytes => 'Max video bytes';

  @override
  String get mediaSettingsBudget => 'Cost protection';

  @override
  String get mediaSettingsDailyBudget => 'Daily budget (CNY)';

  @override
  String get mediaSettingsDailyBudgetHint => 'Resets on the Shanghai date; generation pauses once it\'s used up';

  @override
  String get mediaSettingsUnknownPriceHold => 'Hold per request when the price is unknown (CNY)';

  @override
  String get mediaSettingsUnknownPriceHoldHint => 'Reserved per request; not a cap the provider charges by';

  @override
  String get mediaSettingsApiKey => 'API key';

  @override
  String get mediaSettingsReuseKey => 'Reuse key';

  @override
  String get mediaSettingsReuseKeyHint =>
      'Images and video from one provider can share one API key; no need to enter it again.';

  @override
  String get mediaSettingsReuseKeyNone => 'No other service from this provider yet.';

  @override
  String get mediaSettingsReuseKeyShared => 'Shared';

  @override
  String get mediaSettingsModels => 'Models';

  @override
  String get mediaSettingsModelsEmpty => 'The catalogue has no models for this protocol';

  @override
  String get mediaSettingsModelKeepOne => 'Keep at least one model';

  @override
  String get mediaSettingsModelMissing => 'Not in the catalogue';

  @override
  String get mediaSettingsAdvanced => 'Advanced';

  @override
  String get mediaSettingsBaseUrl => 'API base URL';

  @override
  String get mediaSettingsBaseUrlInvalid => 'The address must start with https://';

  @override
  String get mediaSettingsProvider => 'Provider id';

  @override
  String get mediaSettingsKeyRef => 'Credential name';

  @override
  String get mediaSettingsKeyRefInvalid => 'Use letters, digits and underscores only';

  @override
  String get mediaSettingsResponseFormat => 'Response format';

  @override
  String get mediaSettingsResponseFormatAuto => 'By protocol';

  @override
  String get mediaSettingsServiceId => 'Service ID';

  @override
  String get mediaSettingsServiceGone => 'This service is gone';

  @override
  String get mediaSettingsServiceGoneBody => 'It may have been removed elsewhere. Go back to add it again.';

  @override
  String get mediaSettingsDelete => 'Delete service';

  @override
  String mediaSettingsDeleteTitle(String name) {
    return 'Delete “$name”?';
  }

  @override
  String get mediaSettingsDeleteBody =>
      'Only this host\'s service entry is removed; the API key is kept. Defaults pointing at it are cleared too.';

  @override
  String get mediaSettingsNoImageModels => 'The catalogue has no image models yet';

  @override
  String get mediaSettingsNoAvailableService => 'No service is ready yet (add one and enter its key)';

  @override
  String get mediaSettingsNoImageService => 'No image service is ready yet (add one and enter its key)';

  @override
  String get mediaSettingsNoVideoService => 'No video service is ready yet (add one and enter its key)';

  @override
  String get mediaSettingsKeyExternal => 'Managed by another setting; only referenced here';

  @override
  String get mediaSettingsEnabledHint => 'Turns this service off for generation';

  @override
  String get mediaConfigKeySaved => 'Saved · not verified';

  @override
  String get mediaConfigKeyUnknown => 'Status unavailable';

  @override
  String get mediaConfigKeyNote =>
      'Key status comes from the host. Saving doesn\'t verify your credentials or model access.';

  @override
  String mediaConfigConsumers(String services) {
    return 'Used by: $services. Changing or removing this key affects them all, and other host integrations may use it too.';
  }

  @override
  String get mediaConfigCheck => 'Check saved configuration';

  @override
  String get mediaConfigCheckNote =>
      'Checks your local config only—no network calls or charges.\n\nDoesn\'t verify keys, connectivity, balance, model access, or region; the host has the final say.';

  @override
  String get mediaConfigCheckReady => 'No local configuration issues found';

  @override
  String get mediaConfigCheckMissingKey => 'The host has not reported a saved key.';

  @override
  String get mediaConfigCheckModels =>
      'No models selected, or some are missing from the catalog or use another protocol.';

  @override
  String get mediaConfigCheckDisabled => 'This service is switched off.';

  @override
  String get mediaConfigUrlInvalid =>
      'Enter an HTTPS API root with a host—no credentials, query params, fragments, or spaces.';

  @override
  String get mediaConfigUrlEndpoint =>
      'This looks like a full endpoint. Enter just the API root—the host appends the rest.';

  @override
  String get mediaConfigUrlRoot => 'This protocol only needs the origin (https://host), with no API path.';

  @override
  String get mediaConfigUrlHint =>
      'Enter the API root, not a generation endpoint. Keep the prefix for OpenAI-compatible APIs (e.g. /v1).';

  @override
  String get mediaConfigPreview => 'Create request preview';

  @override
  String get mediaConfigPreviewNote =>
      'Shows the create/generate request only (edits and status checks may use other paths). Doesn\'t confirm connectivity or host acceptance.';

  @override
  String get mediaConfigPreviewUnavailable => 'Request path unavailable in this host catalogue.';

  @override
  String get mediaConfigTargetTitle => 'Reuse key at a different target?';

  @override
  String mediaConfigTargetBody(String before, String after) {
    return 'Target will change from $before to $after, and future requests may send your key there.\n\nOnly continue if you trust it; the host still validates this change.';
  }

  @override
  String get mediaConfigTargetConfirm => 'Trust target and continue';

  @override
  String get mediaVideoLoading => 'Loading video…';

  @override
  String get mediaVideoCannotPlay => 'This video could not be played here. Retry or open it in another app.';

  @override
  String get mediaVideoUnsupported =>
      'In-app video playback is not available in this build. Save the video or open it in another app.';

  @override
  String get mediaVideoPlay => 'Play';

  @override
  String get mediaVideoPause => 'Pause';

  @override
  String get mediaVideoSaveFailed => 'Couldn’t save the video. Try again.';

  @override
  String get mediaImageLoading => 'Loading image';

  @override
  String get mediaImageReload => 'Reload image';

  @override
  String get mediaImageReloadHint => 'Reads the file again; does not generate again or incur generation charges';

  @override
  String get mediaVideoNoPoster => 'Tap to play video';

  @override
  String mediaSavedFilesCount(int count) {
    return 'Saved $count files to gallery';
  }

  @override
  String get modeSheetTitle => 'Mode';

  @override
  String get modeKeyTooltip => 'Switch mode';

  @override
  String get modeWork => 'Work';

  @override
  String get modeWorkSubtitle => 'Get things done with DSH';

  @override
  String get modeCompanionShort => 'Companion';

  @override
  String get modeTavernSubtitle => 'Import a character card and start a story';

  @override
  String get modeStartup => 'Open on launch';

  @override
  String get nativeReaderTitle => 'Native chat reader';

  @override
  String get nativeReaderLive => 'Live text';

  @override
  String get nativeReaderLimited => 'Recent text only. Long messages may be shortened.';

  @override
  String get nativeReaderAgent => 'Assistant';

  @override
  String get nativeReaderSearch => 'Search messages';

  @override
  String get nativeReaderEmpty => 'No matching messages';

  @override
  String get nativeReaderUnavailable => 'Could not open the chat reader';

  @override
  String get nativeSessionTitle => 'Native local reads (experimental)';

  @override
  String get nativeSessionHint =>
      'Applies only to main chats on this device’s local engine. Turn off to use compatibility mode. Sending and approvals stay the same. Restart the app to apply.';

  @override
  String get nativeRemoteSessionTitle => 'Native remote reads (experimental)';

  @override
  String get nativeRemoteSessionHint =>
      'SSH and paired computers with DSH only. Force-close and relaunch the app to apply. Relays continue using Dart.';

  @override
  String get nativeSessionEnabled => 'Native reads allowed for this launch';

  @override
  String get nativeSessionDisabled => 'Using Dart reads for this launch';

  @override
  String get nativeSessionRestart => 'Changes take effect on next cold start';

  @override
  String get nativeSessionSaveFailed => 'Couldn’t save switch state. Please try again.';

  @override
  String get nativeSessionUnavailable => 'Couldn’t get subscription status';

  @override
  String nativeSessionSubscriptions(int count) {
    return 'Active native subscriptions: $count';
  }

  @override
  String get nearbyThisChat => 'This chat';

  @override
  String get nearbyPermissionTitle => 'Permissions for this chat';

  @override
  String nearbyNewChatDefault(String name) {
    return 'New chats: $name';
  }

  @override
  String get nearbySetAsDefault => 'Use for new chats';

  @override
  String get nearbyManageModels => 'Manage models';

  @override
  String nearbyPermissionPill(String name) {
    return 'Permissions for this chat: $name';
  }

  @override
  String get nearbyChange => 'Change';

  @override
  String get performanceTitle => 'Performance';

  @override
  String get performanceAuto => 'Auto';

  @override
  String get performanceFull => 'Full';

  @override
  String get performanceLight => 'Light';

  @override
  String get performanceAutoHint => 'Adjust default effects for this device';

  @override
  String get performanceFullHint => 'Keep blur and animation';

  @override
  String get performanceLightHint => 'Reduce ongoing effects and resource use';

  @override
  String get performanceChoiceHint => 'Your pet and engine choices take priority';

  @override
  String get performanceCooling => 'Reducing effects until the device cools';

  @override
  String get performanceEffects => 'Interface effects';

  @override
  String get performanceBlur => 'Glass blur';

  @override
  String get performanceAnimations => 'Interface animation';

  @override
  String get performanceSystemMotion => 'Also follows the system\'s remove animations setting';

  @override
  String get performanceFluid => 'Fluid motion';

  @override
  String get performanceFluidHint =>
      'Springy releases, a soft glow under your finger, cards that open into pages. Costs almost no battery';

  @override
  String get performanceMotionDetails => 'Motion details';

  @override
  String get performanceMotionDetailsHint => 'Tune progressive blur, shimmer, and text reveal';

  @override
  String get performanceProgressiveBlur => 'Progressive edge blur';

  @override
  String get performanceProgressiveBlurHint => 'Soften content fading under top and bottom bars';

  @override
  String get performanceTextShimmer => 'Thinking text shimmer';

  @override
  String get performanceTextShimmerHint => 'Subtle sheen across thinking and active status labels';

  @override
  String get performanceTextScramble => 'Text scramble reveal';

  @override
  String get performanceTextScrambleHint => 'Decode-style character transition on status and title changes';

  @override
  String get performanceDynamicToolbar => 'Dynamic toolbar motion';

  @override
  String get performanceDynamicToolbarHint => 'Spring transitions when toolbars expand and settle';

  @override
  String get performanceFollowMode => 'Follow the performance mode';

  @override
  String get performanceRemoteHint => 'Connect to a computer or server to reduce work on this phone';

  @override
  String get performanceRefresh => 'Refresh rate';

  @override
  String get performanceRefreshMax => 'Max';

  @override
  String get performanceRefreshSystem => 'System';

  @override
  String get performanceRefreshHint =>
      'Auto: fastest while drawing, handed back when still; System: the system decides.';

  @override
  String get performanceRefreshHintOhos =>
      'Auto: fastest while things move, handed back when still; Max: always fastest, more battery and heat; System: asks for nothing extra.';

  @override
  String get performanceFrameCache => 'Frame cache';

  @override
  String get performanceFrameCacheHint => 'Smoother, with slightly more touch delay';

  @override
  String get searchKwRefreshRate => 'refresh rate high refresh 120Hz 90Hz smooth';

  @override
  String pickerContextWindow(String tokens) {
    return 'Context window: $tokens tokens';
  }

  @override
  String get pickerSupportsImage => 'Image input';

  @override
  String get pickerTextInput => 'Text input';

  @override
  String get pickerMaxModeScope =>
      'Applies to all chats using this model. The larger window enables Max and uses Max pricing.';

  @override
  String get pickerTraeLight => 'Light';

  @override
  String get pickerModelScope => 'Shared by chats using this model.';

  @override
  String get pickerAccountScope => 'Shared by chats using this model on the current provider account.';

  @override
  String get pickerPairedRoutes => 'This model is shared by Codex and the gateway; changing it updates both routes.';

  @override
  String get pickerVerifyAgain => 'Change not confirmed · Read again';

  @override
  String pickerDefaultWindow(String size) {
    return 'Default ($size)';
  }

  @override
  String get pickerTeamTitle => 'Use agent teams';

  @override
  String get pickerTeamScope => 'Only for this root chat and its subagents';

  @override
  String get pickerTeamDisable => 'Turn off team collaboration';

  @override
  String get pickerTeamDisableNote =>
      'Future steps will not use team tools. Prompt caches may be affected. Existing tasks, subagents and history are kept.';

  @override
  String get pickerTeamLocation =>
      'In the main chat, tap the model name beside the composer and switch on “Use agent teams”.';

  @override
  String get phoneDiagnosticsCollecting => 'Collecting…';

  @override
  String get phoneDiagnosticsPacking => 'Packing…';

  @override
  String get phoneDiagnosticsSharing => 'Opening share sheet…';

  @override
  String get phoneDiagnosticsSaving => 'Saving to Downloads…';

  @override
  String get phoneDiagnosticsShare => 'Share diagnostics bundle';

  @override
  String get phoneDiagnosticsShareHint => 'Attach to a bug report';

  @override
  String get phoneDiagnosticsSave => 'Save to Downloads';

  @override
  String get phoneDiagnosticsSaveHint => 'Save in Downloads/DSH-Go';

  @override
  String get phoneDiagnosticsNote =>
      'Includes versions, device info, logs and the latest crash. No API keys or tokens.';

  @override
  String get phoneDiagnosticsExport => 'Export diagnostics bundle';

  @override
  String get phoneSafeMode => 'Safe mode';

  @override
  String get phoneEngineStartingSafeEllipsis => 'Starting in Safe mode…';

  @override
  String get phoneEngineStartingEllipsis => 'Starting…';

  @override
  String get phoneEngineTidyingFilesEllipsis => 'Tidying plugin files…';

  @override
  String get phoneEngineStoppingEllipsis => 'Stopping…';

  @override
  String get phoneEngineStoppedNextSafe => 'Stopped · Next start in Safe mode';

  @override
  String get phoneEngineInstallingRuntime => 'Installing runtime…';

  @override
  String get phoneEngineRuntimeNotInstalled => 'Runtime not installed';

  @override
  String get phoneEngineErrorSeeLogs => 'Engine error. See logs for details.';

  @override
  String get phoneEngineTitle => 'Local engine';

  @override
  String get phoneEngineLocal => 'This phone’s engine';

  @override
  String get phoneEngineLogs => 'Logs';

  @override
  String get phoneEngineAutoStart => 'Start when DSH Pocket opens';

  @override
  String get phoneEngineKeepAlive => 'Background running';

  @override
  String get phoneEngineKeepAliveHint => 'Prevent Android from stopping the engine';

  @override
  String get phoneEngineDiagnostics => 'Diagnostics';

  @override
  String get phoneEngineDiagnosticsHint => 'Runtime info and bug reports';

  @override
  String get phoneEngineRuntime => 'Runtime';

  @override
  String get phoneEngineArchitecture => 'Architecture';

  @override
  String get phoneEngineStopTitle => 'Stop the engine?';

  @override
  String get phoneEngineStopBody => 'Active chats will be interrupted. You can start it again anytime.';

  @override
  String get phoneEngineInstallRuntime => 'Install runtime';

  @override
  String get phoneEngineStartAgain => 'Start again';

  @override
  String get phoneEngineStart => 'Start';

  @override
  String get phoneEngineRestart => 'Restart';

  @override
  String get phoneEngineResetFailed => 'Couldn’t reset';

  @override
  String get phoneEngineReset => 'Reset runtime';

  @override
  String get phoneEngineResetHint => 'Delete chats and files, then extract again';

  @override
  String get phoneEngineResetTitle => 'Reset the runtime?';

  @override
  String get phoneResetAlsoDeletes =>
      'Everything else in /root is deleted too—workspace files, AGENTS.md, and plugin data (such as memories).';

  @override
  String get phoneEngineKeepUiSkills => 'Keep interface settings and skills';

  @override
  String get phoneEngineKeepPluginsSettings => 'Keep installed plugins and settings';

  @override
  String get phoneEngineDeleteReset => 'Delete and reset';

  @override
  String get phoneEngineNotInstalled => 'Not installed';

  @override
  String get phoneEngineInstalling => 'Installing';

  @override
  String get phoneEngineStoppedSafe => 'Stopped · Safe mode';

  @override
  String get phoneEngineStartingSafe => 'Starting in Safe mode';

  @override
  String get phoneEngineStarting => 'Starting';

  @override
  String get phoneEngineTidyingFiles => 'Tidying plugin files';

  @override
  String get phoneEngineRunningProbation => 'Running · Trial';

  @override
  String get phoneEngineStartupFailed => 'Couldn’t start';

  @override
  String get phoneEngineCrashed => 'Crashed';

  @override
  String get phoneEngineKilled => 'Stopped by Android';

  @override
  String get phoneEngineError => 'Something went wrong';

  @override
  String get phoneEngineRuntimeCorrupt => 'The bundled runtime is damaged. Reinstall DSH.';

  @override
  String get phoneEngineExited => 'The engine quit unexpectedly';

  @override
  String get phoneEngineRuntimeMissing => 'The runtime isn’t installed yet';

  @override
  String get phoneEngineSafeUnsupported => 'This runtime doesn’t support Safe mode. Update DSH.';

  @override
  String get phoneEngineRuntimeIncomplete => 'The bundled runtime is incomplete. Reinstall DSH.';

  @override
  String get phoneLogEmpty => 'No logs yet';

  @override
  String get phoneLogShareTitle => 'DSH engine logs';

  @override
  String get phoneLogCopyAll => 'Copy all';

  @override
  String get phoneBackgroundAllow => 'Allow access';

  @override
  String get phoneToolScreen => 'Read screen';

  @override
  String get phoneToolCollect => 'Scroll and collect';

  @override
  String get phoneToolTap => 'Tap';

  @override
  String get phoneToolType => 'Type';

  @override
  String get phoneToolScroll => 'Swipe';

  @override
  String get phoneToolKey => 'Press key';

  @override
  String get phoneToolTapCoordinates => 'Tap coordinates';

  @override
  String get phoneToolHandoff => 'Hand back to you';

  @override
  String get phoneToolOpenApp => 'Open app';

  @override
  String get phoneToolListApps => 'View apps';

  @override
  String get phoneToolIntent => 'System action';

  @override
  String get phoneToolNotify => 'Send notification';

  @override
  String get phoneToolClipboard => 'Clipboard';

  @override
  String get phoneToolAction => 'Action';

  @override
  String get phoneDecisionContinued => 'You continued';

  @override
  String get phoneDecisionDone => 'Executed';

  @override
  String get phoneDecisionAllowed => 'You allowed it';

  @override
  String get phoneDecisionPauseExpired => 'Paused too long';

  @override
  String get phoneDecisionBlocked => 'Blocked';

  @override
  String get phoneDecisionTimeout => 'Timed out';

  @override
  String get phoneDecisionUnavailable => 'Unavailable';

  @override
  String get phoneDecisionScreenChanged => 'Screen changed';

  @override
  String get phoneDecisionFailed => 'Didn’t work';

  @override
  String get phoneActionLogTitle => 'Action log';

  @override
  String get phoneActionLogSubtitle => 'Records actions, never screen contents';

  @override
  String get phoneActionLogRefresh => 'Refresh';

  @override
  String get phoneActionLogEmpty => 'No actions yet';

  @override
  String get phoneActionLogEmptyHint => 'Every step DSH takes on your phone appears here';

  @override
  String get phoneAppRuleDeny => 'Hands off';

  @override
  String get phoneAppRuleConfirm => 'Every step';

  @override
  String get phoneAppRuleNormal => 'As usual';

  @override
  String get phoneAppRuleDenyHint => 'No reading or tapping. Default for banking and payment apps.';

  @override
  String get phoneAppRuleConfirmHint => 'Can read. Asks before tapping or typing.';

  @override
  String get phoneAppRuleNormalHint => 'Asks only before sensitive actions, like sending';

  @override
  String get phoneAppRulesTitle => 'App rules';

  @override
  String get phoneAppRulesSubtitle => 'Unlisted apps work as usual. Sensitive actions still need approval.';

  @override
  String get phoneAppRulesUnavailable => 'Can’t read app rules';

  @override
  String get phoneTryLater => 'Try again later';

  @override
  String get phoneAppRulesChanged => 'As usual · Changed by you';

  @override
  String get phoneAppRulesAdd => 'Add app';

  @override
  String get phoneAppRulesAddHint => 'Add by package name';

  @override
  String get phoneSensitiveActionsNote => 'Passwords, verification codes, payments and system settings are up to you';

  @override
  String get phoneAppRulesSaveFailed => 'Couldn’t save. Try again later.';

  @override
  String get phoneAppRulesAcceptRisk => 'Change anyway';

  @override
  String get phoneAppRulesPackage => 'Package name';

  @override
  String get phoneAppRulesPackageHint => 'Find it in Settings → Apps → App info';

  @override
  String get phoneAlwaysAllowTitle => 'Always allow';

  @override
  String get phoneAlwaysAllowOff => 'Off';

  @override
  String phoneAlwaysAllowCount(int count) {
    return '$count apps allowed';
  }

  @override
  String get phoneAlwaysAllowSwitchHint => 'Send content to the apps you pick without asking';

  @override
  String get phoneAlwaysAllowWarning =>
      'Once on, DSH sends content to these apps without asking—and sent items can’t be undone.';

  @override
  String get phoneAlwaysAllowConfirm => 'Turn on';

  @override
  String get phoneAlwaysAllowAdd => 'Add app';

  @override
  String get phoneAlwaysAllowEmpty => 'No apps allowed yet';

  @override
  String get phoneAlwaysAllowRemove => 'Remove';

  @override
  String get phoneAlwaysAllowSaveFailed => 'Couldn’t save';

  @override
  String get phoneDndRequiresAndroid => 'Requires Android 14 or later';

  @override
  String get phoneDndHiddenScreen => 'Works on a hidden screen';

  @override
  String get phoneNotReadyYet => 'Not ready yet';

  @override
  String get phoneActionFailedLater => 'Couldn’t complete. Try again later.';

  @override
  String get phoneDndDisabled => 'Non-disruptive mode is off';

  @override
  String get phoneDndEnabled => 'Non-disruptive mode is on';

  @override
  String get phoneDndShizukuPermissionFailed =>
      'Not authorized. Allow DSH Pocket in Shizuku’s “Application management”.';

  @override
  String get phoneDndPairedConnect => 'Paired. Tap “Connect”.';

  @override
  String get phoneDndTitle => 'Non-disruptive mode';

  @override
  String get phoneDndSubtitle => 'Works on a hidden screen while you use your phone';

  @override
  String get phoneDndUnsupported => 'This phone needs Android 14 or later to use this feature.';

  @override
  String get phoneDndRequirements => 'Requirements';

  @override
  String get phoneDndKeepUnlocked => 'Keep the screen on and unlocked.';

  @override
  String get phoneDndReactivate => 'Reactivate after restarting your phone.';

  @override
  String get phoneDndKeepDebugging => 'With Shizuku or Direct ADB, stay on Wi-Fi with Wireless debugging on.';

  @override
  String get phoneReady => 'Ready';

  @override
  String get phoneDndDirectAdb => 'Direct ADB';

  @override
  String get phoneDndChannels => 'Connection';

  @override
  String get phoneDndShizukuFor => 'Phones with the Shizuku app';

  @override
  String get phoneDndSuiFor => 'Sui module on Magisk or KernelSU';

  @override
  String get phoneDndRootFor => 'Rooted phones';

  @override
  String get phoneDndAdbFor => 'No extra app, uses wireless debugging';

  @override
  String get phoneDndStateInUse => 'In use';

  @override
  String get phoneDndStateNotReady => 'Not ready';

  @override
  String get phoneDndStateUsable => 'Ready';

  @override
  String get phoneDndStateNeedsGrant => 'Needs permission';

  @override
  String get phoneDndStateNotRunning => 'Not running';

  @override
  String get phoneDndStateNotInstalled => 'Not installed';

  @override
  String get phoneDndStateNotFound => 'Not found';

  @override
  String get phoneDndStateViaSui => 'Via Sui';

  @override
  String get phoneDndStateWaiting => 'Waiting';

  @override
  String get phoneDndStateDisconnected => 'Not connected';

  @override
  String get phoneDndStateNotPaired => 'Not paired';

  @override
  String get phoneDndShizukuViaSui => 'On this phone the Shizuku interface comes from Sui. Use Sui instead.';

  @override
  String get phoneDndSuiMissing =>
      'Sui not detected. Install the Sui module in Magisk or KernelSU, reboot, and come back.';

  @override
  String get phoneDndSuiRunning => 'Sui interface available';

  @override
  String get phoneDndSuiStopped =>
      'Sui interface unavailable. Check that the Sui module is enabled, reboot, and retry.';

  @override
  String get phoneDndSuiAllSet => 'Sui is running and authorized. Connect the background screen next.';

  @override
  String get phoneDndSuiPermissionFailed =>
      'Couldn’t ask Sui for permission. Check that the Sui module is enabled and try again.';

  @override
  String get phoneDndRootWaiting => 'Waiting for root. Answer your root manager’s prompt.';

  @override
  String get phoneDndRootConnected =>
      'Root connected. If it drops, select it here again—or enable “Keep root channel” under More settings for automatic re-requests.';

  @override
  String get phoneDndRootConnectedKept => 'Root connected. If it drops, DSH Pocket requests it again automatically.';

  @override
  String get phoneDndRootRetry => 'Ask for root again';

  @override
  String get phoneDndInstallShizuku => 'Install Shizuku first (free and open source).';

  @override
  String get phoneDndOpenShizukuSite => 'Open Shizuku website';

  @override
  String get phoneDndStartShizuku =>
      'Open Shizuku on Wi-Fi and follow “Start via Wireless debugging”. This page refreshes when you return.';

  @override
  String get phoneDndGrantShizukuHint => 'Shizuku is running. Allow DSH Pocket to use it next.';

  @override
  String get phoneDndGrantShizuku => 'Allow DSH Pocket';

  @override
  String get phoneDndShizukuAllSet => 'Shizuku is running and authorized. Connect the background screen next.';

  @override
  String get phoneDndShizukuInstalled => 'Shizuku installed';

  @override
  String get phoneDndShizukuRunning => 'Shizuku running';

  @override
  String get phoneDndShizukuGranted => 'DSH Pocket allowed';

  @override
  String get phoneDndShizukuCompatibility =>
      'This Android version has compatibility issues with the official Shizuku release.';

  @override
  String get phoneDndWirelessDebuggingOn => 'Wireless debugging on';

  @override
  String get phoneDndPaired => 'Paired';

  @override
  String get phoneDndConnected => 'Connected';

  @override
  String get phoneDndDeveloperOptionsStep =>
      'Enable Developer options: tap “Build number” 7 times in “About phone”.\n\nOn Xiaomi, tap “OS version” in “My device → Detailed info and specs”; on vivo, tap “Software version”.';

  @override
  String get phoneDndWirelessDebuggingStep =>
      'On Wi-Fi, turn on “Wireless debugging” in Developer options (usually under “System” or “Additional settings”).';

  @override
  String get phoneDndStartPairingStep => 'Return here and tap “Start pairing”. DSH sends a notification.';

  @override
  String get phoneDndGetPairingCodeStep =>
      'In “Wireless debugging”, tap “Pair device with pairing code” to get the 6-digit code.';

  @override
  String get phoneDndEnterPairingCodeStep => 'Enter the code in DSH’s notification, then tap “Connect” once paired.';

  @override
  String get phoneDndStartPairing => 'Start pairing';

  @override
  String get phoneDndPairingNotificationSent => 'Notification sent. Get the code in “Wireless debugging”.';

  @override
  String get phoneDndManualEntry => 'Enter manually';

  @override
  String get phoneDndConnect => 'Connect';

  @override
  String get phoneDndManualEntryHint => 'No input field in the notification? Use “Enter manually”.';

  @override
  String get phoneDndXiaomiUsbHint =>
      'Turning on “USB debugging (Security settings)” requires a SIM card and a Xiaomi account.';

  @override
  String get phoneDndEnterCodeTitle => 'Enter pairing code';

  @override
  String get phoneDndCodeLabel => '6-digit pairing code';

  @override
  String get phoneDndPortLabel => 'Port (optional)';

  @override
  String get phoneDndPortHint => 'The number after the colon in “IP address & port” below the pairing code';

  @override
  String get phoneDndPair => 'Pair';

  @override
  String get phoneConfirmAsk => 'Always ask';

  @override
  String get phoneConfirmTask => 'This task';

  @override
  String get phoneConfirmAlways => 'Always skip';

  @override
  String get phoneConfirmAskHint => 'Asks before entering a new app, sending, deleting or paying';

  @override
  String get phoneConfirmTaskHint => 'Asks once this round';

  @override
  String get phoneConfirmAlwaysHint => 'Acts without asking';

  @override
  String get phoneConfirmTitle => 'Confirmation';

  @override
  String get phoneConfirmAlwaysTitle => 'Always skip confirmation?';

  @override
  String get phoneConfirmAlwaysBody => 'Opening apps, tapping, sending and deleting will happen without asking you.';

  @override
  String get phoneConfirmSaveFailed => 'Couldn’t change. Try again later.';

  @override
  String get phoneEnableFailed => 'Couldn’t turn on. Try again later.';

  @override
  String get phoneDisableFailed => 'Couldn’t turn off. Try again later.';

  @override
  String get phoneEnabled => 'On';

  @override
  String get phoneDisabled => 'Off';

  @override
  String get phoneOpenAccessibilityFailed => 'Can’t open settings. Find DSH in Settings → Accessibility.';

  @override
  String get phoneOpenAppInfoFailed => 'Can’t open app info. Find DSH Pocket in Settings → Apps.';

  @override
  String get phoneStopFailed => 'Couldn’t stop. Tap “Stop” on the floating bar or notification.';

  @override
  String get phoneControlTitle => 'Phone control';

  @override
  String get phoneControlSubtitle => 'Reads the screen and taps for you. Stop anytime.';

  @override
  String get phoneControlWorking => 'Operating your phone';

  @override
  String get phoneControlTaskNoConfirmHint =>
      'Confirmation skipped for this task · Pause or stop from the floating bar';

  @override
  String get phoneControlFloatingBarHint => 'Pause or stop from the floating bar';

  @override
  String get phoneControlAdvanced => 'More settings';

  @override
  String get phoneDndMoreChannels => 'More connections (Root / Sui)';

  @override
  String get phoneDndChangeChannel => 'Change connection';

  @override
  String get phoneDndPairingHelp => 'Pairing help / manual entry';

  @override
  String get phoneDndConnectHelp => 'Cannot connect?';

  @override
  String get phoneDndPairNext =>
      'Turn on “Wireless debugging” in Developer options, tap “Start pairing”, then enter the code in the notification.';

  @override
  String get phoneControlKeepAliveHint => 'Prevent Android from turning off accessibility';

  @override
  String get phoneControlReadingEllipsis => 'Reading…';

  @override
  String get phoneControlNotReady => 'Not ready';

  @override
  String get phoneControlNotEnabled => 'Off';

  @override
  String get phoneControlSafeModeNotLoaded => 'Not loaded in Safe mode';

  @override
  String get phoneControlLocalOnly => 'Only available with this phone’s engine';

  @override
  String get phoneControlAfterEngineStarts => 'Takes effect when the engine starts';

  @override
  String get phoneControlNeedsAccessibility => 'One step left: turn on accessibility';

  @override
  String get phoneControlReady => 'Ready to control your phone';

  @override
  String get phoneControlSetup => 'Setup';

  @override
  String get phoneControlAccessibilityService => 'Accessibility service';

  @override
  String get phoneControlAccessibilityReady => 'Ready to read the screen and tap';

  @override
  String get phoneControlAccessibilityReconnect => 'Service disconnected. Turn it off and on again.';

  @override
  String get phoneControlAccessibilityHint => 'Needed to read the screen and tap';

  @override
  String get phoneControlGoSettings => 'Open settings';

  @override
  String get phoneControlGoEnable => 'Turn on';

  @override
  String get phoneControlAccessibilityBlocked => 'Accessibility switch disabled?';

  @override
  String get phoneControlRestrictedAfterAttempt =>
      'Looks like it didn’t turn on. Sideloaded apps need “Allow restricted settings” first.';

  @override
  String get phoneControlRestrictedHint => 'Sideloaded apps need “Allow restricted settings” first';

  @override
  String get phoneControlNotifications => 'Notifications';

  @override
  String get phoneControlNotificationsPairingHint => 'Used for approvals, stopping and pairing codes';

  @override
  String get phoneControlNotificationsHint => 'Needed for approvals and the “Stop” button';

  @override
  String get phoneControlAllowed => 'Allowed';

  @override
  String get phoneControlTry => 'Try it';

  @override
  String get phoneControlReadScreen => 'Read current screen';

  @override
  String get phoneControlReadScreenHint => 'See what DSH reads, without sending it to the model';

  @override
  String get phoneControlEnableAccessibilityFirst => 'Turn on the accessibility service first';

  @override
  String get phoneControlLoading => 'Loading';

  @override
  String get phoneControlRules => 'Rules';

  @override
  String get phoneControlRecentActions => 'Recent actions';

  @override
  String get phoneControlRecentActionsHint => 'Every step is logged, without screen contents';

  @override
  String get phoneControlAllActions => 'All actions';

  @override
  String get phoneControlModuleNotReady => 'Phone control isn’t ready in this version';

  @override
  String get phoneControlSafeModeUnavailable => 'Unavailable in Safe mode';

  @override
  String get phoneControlSafeModeHint => 'Safe mode skips plugins. Switch to normal mode to use this.';

  @override
  String get phoneControlRemoteHost => 'Connected to a remote host';

  @override
  String get phoneControlCapabilities => 'What you can do';

  @override
  String get phoneControlIntents => 'Alarms, events, maps, sharing';

  @override
  String get phoneControlNoExtraPermissions => 'No extra permissions needed';

  @override
  String get phoneControlReadToTable => 'Read the screen into tables or tasks';

  @override
  String get phoneControlNeedsAccessibilityHint => 'Requires accessibility';

  @override
  String get phoneControlTapType => 'Tap and type for you';

  @override
  String get phoneControlSensitiveHint => 'Asks before sending or buying. Never pays.';

  @override
  String get phoneDisclosureWhatTitle => 'What it reads';

  @override
  String get phoneDisclosureWhatBody => 'Text on screen—plus a screenshot when using a vision model.';

  @override
  String get phoneDisclosureWhenTitle => 'When it reads';

  @override
  String get phoneDisclosureWhenBody =>
      'Only when you run a task or tap “Read current screen”—never in the background.';

  @override
  String get phoneDisclosureWhoTitle => 'Who receives it';

  @override
  String get phoneDisclosureWhoBody =>
      'Sent to your chosen cloud DeepSeek model; bank card and ID numbers are masked first.';

  @override
  String get phoneDisclosureNeverTitle => 'What it won’t do by default';

  @override
  String get phoneDisclosureNeverBody =>
      'Never enters passwords/codes or changes system settings (hands back to you instead), and stays out of banking and payment apps.';

  @override
  String get phoneDisclosureStopTitle => 'Stop anytime';

  @override
  String get phoneDisclosureStopBody =>
      'Use the floating bar anytime to pause, stop, or steer. Keep your phone unlocked and screen on.';

  @override
  String get phoneDisclosureTitle => 'Before turning on Phone control';

  @override
  String get phoneDisclosureIntro =>
      'DSH reads your screen and taps for you to get tasks done. Here’s what to know first:';

  @override
  String get phoneDisclosureRestartNote => 'The engine will restart, interrupting any reply in progress';

  @override
  String get phoneDisclosureNotNow => 'Not now';

  @override
  String get phoneDisclosureAgreeEnable => 'Agree';

  @override
  String get phoneCheckUnknown => 'Not sure';

  @override
  String get phoneCheckYes => 'Yes';

  @override
  String get phoneCheckNotYet => 'Not yet';

  @override
  String get phoneRomStock => 'Stock / Other';

  @override
  String get phoneRestrictedAccessibility => 'Accessibility';

  @override
  String get phoneRestrictedOpenAccessibility => 'Turn on accessibility';

  @override
  String get phoneRestrictedOverlay => 'Floating window';

  @override
  String get phoneRestrictedOpenOverlay => 'Turn on floating window';

  @override
  String get phoneRestrictedTryAccessibility =>
      'First tap DSH in “Accessibility”, then tap “OK” on the “Restricted setting” alert so the option below appears.';

  @override
  String get phoneRestrictedOpenInfoStep => 'Return here and tap “Open app info”.';

  @override
  String get phoneRestrictedBackAccessibility => 'Return to “Accessibility” and turn on DSH.';

  @override
  String get phoneRestrictedMenuStep =>
      'Tap the three dots at the top right, choose “Allow restricted settings”, and verify your screen lock.';

  @override
  String get phoneRestrictedTryOverlay =>
      'First tap DSH Pocket in floating window settings, then tap “OK” on the “Restricted setting” alert so the option below appears.';

  @override
  String get phoneRestrictedBackOverlay => 'Return to floating window settings and turn on DSH Pocket.';

  @override
  String get phoneRestrictedHuaweiOverlay =>
      'HarmonyOS 4 and earlier usually skip this—just enable DSH Pocket in floating window settings.';

  @override
  String get phoneRestrictedHuaweiAccessibility =>
      'HarmonyOS 4 and earlier usually skip this—just enable DSH in “Accessibility”.';

  @override
  String get phoneRestrictedVivoNote =>
      'Location varies by OriginOS version—if there are no three dots, scroll to the bottom of App info.';

  @override
  String get phoneRestrictedAdvancedStep => 'In “Advanced settings”, find “Allow restricted settings” and turn it on.';

  @override
  String get phoneRestrictedOppoNote =>
      'If ColorOS hides this option, reinstall the DSH APK over the existing app via the built-in Files app (no uninstall needed; data stays), then enable Accessibility.';

  @override
  String get phoneRestrictedHuaweiNote =>
      'If “Restricted setting” appears in Accessibility, follow the “Stock / Other” steps.';

  @override
  String get phoneRestrictedTitle => 'Allow restricted settings';

  @override
  String get phoneRestrictedSteps => 'Steps';

  @override
  String get phoneRestrictedDiagram => 'Illustration';

  @override
  String get phoneRestrictedOpenInfo => 'Open app info';

  @override
  String get phoneRestrictedOpenOverlayFailed =>
      'Can’t open floating window settings. Search for “Floating window” in Settings.';

  @override
  String get phoneRestrictedOpenAccessibilityFailed =>
      'Can’t open accessibility settings. Search for “Accessibility” in Settings.';

  @override
  String get phoneRestrictedFootnote =>
      'Labels vary by phone—search Settings for “Restricted”, or restart your phone if it still won’t enable.';

  @override
  String get phoneRestrictedAppInfo => 'App info';

  @override
  String get phoneRestrictedPermissionsManager => 'Permission manager';

  @override
  String get phoneRestrictedBatterySaver => 'Battery saver';

  @override
  String get phoneRestrictedAdvanced => 'Advanced settings';

  @override
  String get phoneRestrictedPermissions => 'Permissions';

  @override
  String get phoneRestrictedBattery => 'Battery';

  @override
  String get phoneRestrictedDiagramAdvanced =>
      'Illustration: In App info, tap “Advanced settings”, then turn on “Allow restricted settings”.';

  @override
  String get phoneRestrictedDiagramMenu =>
      'Illustration: In App info, tap the three dots at the top right, then choose “Allow restricted settings”.';

  @override
  String get phoneRestrictedCaptionAdvanced => '① Tap “Advanced settings”';

  @override
  String get phoneRestrictedCaptionMenu => '① Tap the three dots';

  @override
  String get phoneRestrictedCaptionToggle => '② Turn on this switch';

  @override
  String get phoneRestrictedCaptionOption => '② Choose this option';

  @override
  String get phoneScreenReadFailed => 'Couldn’t read the screen';

  @override
  String get phoneScreenUnknownReason => 'Unknown reason';

  @override
  String get phoneScreenReadFailedHint =>
      'Check that accessibility is on. Android blocks reading password and payment screens.';

  @override
  String get phoneScreenCurrent => 'Current screen';

  @override
  String get phoneScreenEmpty => '(No readable text on screen)';

  @override
  String get phoneScreenReadNote => 'This is what the model would see. This read wasn’t sent to the model.';

  @override
  String get phoneFailureSafeStartup => 'Couldn’t start even in Safe mode';

  @override
  String get phoneFailureSafeStartupHint => 'Likely a global configuration or runtime issue';

  @override
  String get phoneFailureKilled => 'Android stopped the engine';

  @override
  String get phoneFailureKilledHint => 'Likely low memory or battery restrictions';

  @override
  String get phoneFailureLaunch => 'Local runtime couldn’t start';

  @override
  String get phoneFailureLaunchHint => 'Check the logs, or connect to a remote host to continue';

  @override
  String get phoneFailureTawcHint =>
      'PRoot couldn’t start the local engine. Try launching with tawcroot—your existing runtime and data stay intact.';

  @override
  String get phoneFailureRetryWithTawcroot => 'Start with tawcroot';

  @override
  String get phoneFailureNoSpaceHint => 'Free up some space and try again';

  @override
  String get phoneFailureStartup => 'DSH couldn’t start';

  @override
  String get phoneFailureCrashedEarly => 'DSH crashed soon after starting';

  @override
  String get phoneFailureCrashedLate => 'DSH crashed while running';

  @override
  String get phoneFailureFatal => 'The engine reported a fatal error';

  @override
  String get phoneFailureRestore => 'Restore configuration';

  @override
  String get phoneFailureDisableThirdParty => 'Disable third-party plugins';

  @override
  String get phoneFailureEnterSafe => 'Enter Safe mode';

  @override
  String get phoneFailureStartNormal => 'Start normally';

  @override
  String get phoneFailureGlobalPatch => 'Global patch';

  @override
  String get phoneFailureEnvironment => 'Environment variables';

  @override
  String get phoneSafeMoveAsideTitle => 'Move these files aside first?';

  @override
  String get phoneSafeMoveAsideIntro => 'They affect all configurations, including Safe mode:';

  @override
  String get phoneSafeMoveAsideNote =>
      'Files are only renamed (with .off-timestamp), never deleted—you can rename them back later.';

  @override
  String get phoneSafeStartDirectly => 'Start directly';

  @override
  String get phoneSafeMoveAsideStart => 'Move and start';

  @override
  String get phoneSafeNoRestoreNeeded => 'Configuration matches the last working version. No restore needed.';

  @override
  String get phoneSafeNoRestoreRecord => 'No previous working configuration recorded';

  @override
  String get phoneSafeRestoreTitle => 'Restore the last working configuration?';

  @override
  String get phoneSafeRestoreStart => 'Restore and start';

  @override
  String get phoneSafeRestoredStarting => 'Restored the last working configuration. Starting…';

  @override
  String get phoneSafeRestoreFailed => 'Couldn’t restore';

  @override
  String get phoneSafeStopIncomplete =>
      'Couldn’t confirm the engine stopped, so settings weren’t changed. Check the logs and retry.';

  @override
  String get phoneSafeRestartIncomplete =>
      'Configuration updated, but the engine hasn’t stopped yet. Wait for it to stop, then start it again.';

  @override
  String get phoneSafeRestoreIntro => 'DSH will restore the last working configuration:';

  @override
  String get phoneSafeRestoreSettings => '• Restore settings to that version (save current settings as a backup)';

  @override
  String get phoneSafeRestoreNote =>
      'No plugins are uninstalled and no internet is needed. Re-enable disabled plugins anytime.';

  @override
  String get phoneSafeDisableThirdPartyTitle => 'Disable third-party plugins and restart normally?';

  @override
  String get phoneSafeDisableThirdPartyStart => 'Disable and restart';

  @override
  String get phoneSafeDisableThirdPartyNone => 'No third-party plugins are currently enabled';

  @override
  String get phoneSafeDisableThirdPartyIntro =>
      'These third-party plugins will be disabled before restarting in normal mode:';

  @override
  String get phoneSafeDisableThirdPartyNote =>
      'No plugins are uninstalled and your chats and settings stay intact. Re-enable them anytime in Plugin Manager.';

  @override
  String get phoneSafeDisableThirdPartyStarting => 'Third-party plugins disabled. Starting normally…';

  @override
  String get phoneSafeDisableThirdPartyReopening => 'Third-party plugins disabled. Reopening the app to apply…';

  @override
  String get phoneSafeDisableThirdPartyFailed => 'Couldn’t disable third-party plugins';

  @override
  String get phoneSafeDisableThirdPartySettings => 'Disable third-party plugins and restart';

  @override
  String get phoneSafeLeaveTitle => 'Return to normal mode?';

  @override
  String get phoneSafeLeaveBody =>
      'Starts with your original config and plugins. Web settings changed in Safe mode won’t be kept.';

  @override
  String get phoneSafeLeave => 'Return to normal mode';

  @override
  String get phoneSafeMovePatch => 'Move patch aside';

  @override
  String get phoneSafeMoveFiles => 'Move files aside';

  @override
  String get phoneSafeFailureLog => 'Logs around the failure';

  @override
  String get phoneSafeFailureLogEmpty => 'No output recorded at the time of failure';

  @override
  String get phoneSafeBannerTitle => 'Safe mode · Plugins not loaded';

  @override
  String get phoneSafeBannerProbation => 'Trying normal mode';

  @override
  String get phoneSafeBannerProbationHint =>
      'If no errors occur within 2 minutes, recovery is complete. Otherwise, Safe mode returns automatically.';

  @override
  String get phoneSafeBannerRunningHint => 'Your chats are safe. Fix the configuration, then return to normal mode.';

  @override
  String get phoneSafeBannerFailedHint => 'Couldn’t start even in Safe mode. Check the engine page.';

  @override
  String get phoneSafeBannerStoppedHint => 'Engine stopped. Next start will still use Safe mode.';

  @override
  String get phoneSafeRepair => 'Help me fix it';

  @override
  String get phoneSafeReasonStartup => 'Failed to start twice in a row';

  @override
  String get phoneSafeReasonProbation => 'Crashed again after recovery';

  @override
  String get phoneSafeReasonManual => 'Turned on manually';

  @override
  String get phoneSafeNormalSettingsHint => 'Restart with original configuration and plugins';

  @override
  String get phoneSafeStartSettings => 'Start in Safe mode';

  @override
  String get phoneSafeStartSettingsHint => 'Skip plugins to troubleshoot startup';

  @override
  String get phoneSafeAutoSettings => 'Automatic Safe mode';

  @override
  String get phoneSafeAutoSettingsHint => 'Turn on after repeated startup failures';

  @override
  String get phoneAccentMist => 'Mist';

  @override
  String get phoneAccentDaiqing => 'Teal';

  @override
  String get phoneAccentDusk => 'Dusk';

  @override
  String get phoneAccentTurquoise => 'Aqua';

  @override
  String get phoneAccentAmber => 'Amber';

  @override
  String get phoneAccentGraphite => 'Slate';

  @override
  String get phoneAccentCustom => 'Custom';

  @override
  String phoneEngineInstallPercent(int percent) {
    return 'Installing · $percent%';
  }

  @override
  String phoneEngineStatusSemantics(String prefix, String status) {
    return '$prefix engine: $status';
  }

  @override
  String phoneLogLineCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count lines', one: '1 line');
    return '$_temp0';
  }

  @override
  String phoneSafeDisableThirdPartySettingsHint(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Disable $count enabled third-party plugins and restart normally without uninstalling or deleting chats',
      one: 'Disable 1 enabled third-party plugin and restart normally without uninstalling or deleting chats',
    );
    return '$_temp0';
  }

  @override
  String phoneLogCopiedLines(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Copied $count lines',
      one: 'Copied 1 line',
    );
    return '$_temp0';
  }

  @override
  String phoneAppRuleDefault(String rule) {
    return 'Default: $rule';
  }

  @override
  String phoneAppRulesLoosenTitle(String app) {
    return 'Let DSH operate “$app”?';
  }

  @override
  String phoneAppRulesSkipStepsTitle(String app) {
    return 'Stop confirming each step in “$app”?';
  }

  @override
  String phoneDndBrowserFailed(String url) {
    return 'Can’t open the browser. URL: $url';
  }

  @override
  String phoneDndChannelReady(String channel) {
    return '$channel · Ready';
  }

  @override
  String phoneDndChannelStatus(String channel, String reason) {
    return '$channel · $reason';
  }

  @override
  String phoneDndUsing(String channel) {
    return 'Using $channel';
  }

  @override
  String phoneDndEnableWith(String mode) {
    String _temp0 = intl.Intl.selectLogic(mode, {
      'shizuku': 'Turn on with Shizuku',
      'sui': 'Turn on with Sui',
      'root': 'Turn on with Root',
      'adb': 'Turn on with Direct ADB',
      'other': 'Turn on',
    });
    return '$_temp0';
  }

  @override
  String phoneDndSwitchTo(String mode) {
    String _temp0 = intl.Intl.selectLogic(mode, {
      'shizuku': 'Switch to Shizuku',
      'sui': 'Switch to Sui',
      'root': 'Switch to Root',
      'adb': 'Switch to Direct ADB',
      'other': 'Switch to this channel',
    });
    return '$_temp0';
  }

  @override
  String phoneControlWorkingApp(String app) {
    return 'Operating “$app”';
  }

  @override
  String phoneControlPolicySummary(int denied, int confirmed) {
    String _temp0 = intl.Intl.pluralLogic(
      denied,
      locale: localeName,
      other: '$denied apps off limits',
      one: '1 app off limits',
    );
    String _temp1 = intl.Intl.pluralLogic(
      confirmed,
      locale: localeName,
      other: '$confirmed apps confirm each step',
      one: '1 app confirms each step',
    );
    return '$_temp0 · $_temp1';
  }

  @override
  String phoneControlRemoteHint(String host) {
    return 'DSH on “$host” can’t control this phone. Switch to “This phone” to use it.';
  }

  @override
  String phoneRestrictedSubtitle(String place) {
    return 'Allow this for sideloaded apps to enable the $place switch';
  }

  @override
  String phoneRestrictedDone(String place) {
    return '$place is on. You can go back.';
  }

  @override
  String phoneFailurePlugins(String plugins) {
    return 'May be related to plugins “$plugins”';
  }

  @override
  String phoneFailureRequired(String components) {
    return 'Required components $components failed startup checks';
  }

  @override
  String phoneSafeRestoreAt(String when) {
    return 'DSH will restore the working configuration from $when:';
  }

  @override
  String phoneSafeRestoreDisable(String plugins) {
    return '• Disable: $plugins';
  }

  @override
  String phoneSafeRestoreChanged(String plugins) {
    return '  ($plugins updated since then; can only be disabled for now)';
  }

  @override
  String phoneSafeRestoreEnable(String plugins) {
    return '• Re-enable: $plugins';
  }

  @override
  String phoneSafeTodayTime(String time) {
    return 'Today $time';
  }

  @override
  String phoneSafeReasonPlugins(String plugins) {
    return 'Failed to start twice in a row. Suspected plugins: $plugins';
  }

  @override
  String get phoneListSeparator => ', ';

  @override
  String get phonePluginQuoteSeparator => '”, “';

  @override
  String phoneEngineRunningAt(String address) {
    return 'Running · $address';
  }

  @override
  String phoneEngineSafeAt(String address) {
    return 'Safe mode · $address';
  }

  @override
  String get phoneAppRulesLoosenBody =>
      'Banking and payment apps may detect automation and restrict or freeze accounts. By default, DSH never enters passwords or pays.';

  @override
  String get phoneAppRulesSkipStepsBody =>
      'Apps like WeChat monitor for automation and may force-log out accounts.\n\nUnder “As usual”, only sensitive actions like sending messages still ask first.';

  @override
  String get phoneResetDeletesChatsWorkspaces => 'chats and workspaces';

  @override
  String get phoneResetBodyChatsWorkspaces => 'This will delete chats and workspaces, then reinstall the runtime.';

  @override
  String get phoneResetDeletesWithPlugins => 'chats, workspaces, plugins and settings';

  @override
  String get phoneResetBodyWithPlugins =>
      'This will delete chats, workspaces, plugins and settings, then reinstall the runtime.';

  @override
  String get phoneResetDeletesWithUi => 'chats, workspaces, interface settings and skills';

  @override
  String get phoneResetBodyWithUi =>
      'This will delete chats, workspaces, interface settings and skills, then reinstall the runtime.';

  @override
  String get phoneResetDeletesEverything => 'chats, workspaces, plugins, settings, interface settings and skills';

  @override
  String get phoneResetBodyEverything =>
      'This will delete chats, workspaces, plugins, settings, interface settings and skills, then reinstall the runtime.';

  @override
  String phoneEngineStorageDetails(String needed, String free) {
    return 'Not enough storage: about $needed MB needed, $free MB available';
  }

  @override
  String get phoneControlEnabledRestarting => 'On · Restarting the engine';

  @override
  String get phoneControlDisabledRestarting => 'Off · Restarting the engine';

  @override
  String get phoneControlEnabledPending => 'On · Takes effect when the engine starts';

  @override
  String get phoneReturnAfterDone => 'Back to DSH Pocket when done';

  @override
  String get phoneReturnAfterDoneHint => 'Closes the bar, opens the chat';

  @override
  String get phoneFloatingBar => 'Floating bar';

  @override
  String get phoneIdleOpacity => 'Idle opacity';

  @override
  String get phoneAutoCollapse => 'Collapse when idle';

  @override
  String get phoneAutoCollapseHint => 'Shrinks to a floating dot when idle; when off, collapses only when tapped';

  @override
  String get phoneEdgeGlow => 'Screen edge glow';

  @override
  String get phoneEdgeGlowHint => 'Light round the screen while DSH works';

  @override
  String get phoneSystemIsland => 'Show in the system island';

  @override
  String get phoneSystemIslandHint =>
      'Uses the system island or status-bar chip instead of the floating bar on Android 16 Live Updates and HyperOS Focus devices (Xiaomi, OPPO/OnePlus/realme, Honor, Pixel, Samsung, etc.)';

  @override
  String get phoneSystemIslandOff =>
      'Enable “Live activity” in notification settings first; falls back to the floating bar until then';

  @override
  String get phoneSystemIslandUnsupported => 'This phone has no system island to use; the floating bar shows';

  @override
  String get phoneDeveloperOptions => 'Developer options';

  @override
  String get phoneDirectEngine => 'Direct local engine launch';

  @override
  String get phoneDirectHint =>
      'Experimental and off by default; applies on next start.\n\nSome phones (e.g. Android 16) block direct launch and fall back to compatible launch automatically. Your data stays safe.';

  @override
  String get phoneDirectFailedHint =>
      'Direct launch failed, so compatible launch is in use. Stop the engine and re-enable to try again.';

  @override
  String get phoneDirectCompatibleHint =>
      'Used compatible launch this time (see reason above). Your setting is kept for the next start.';

  @override
  String get phoneDirectStopFirst => 'Stop the local engine before changing its launch method.';

  @override
  String get phoneDirectSafeHint =>
      'Safe mode uses PRoot compatibility for rescue, not as an automatic fallback after Root fails. Returning to normal mode restores your Root or ordinary launch setting.';

  @override
  String get phoneDirectNeedsRuntime => 'This option needs a runtime with direct launch support.';

  @override
  String get phoneDirectChangeFailed => 'Could not change the launch method. Stop the local engine and try again.';

  @override
  String get phoneTawcEngine => 'tawcroot fast launch';

  @override
  String get phoneTawcHint =>
      'On by default; applies on next start (mutually exclusive with Direct launch). Starts ~3× faster and speeds up package installs and apt, falling back to compatible launch if it fails.\n\nThe first start after turning it off converts its hard links back to regular files, so it may take a bit longer.';

  @override
  String get phoneTawcFailedHint =>
      'tawcroot failed to start, so compatible launch is in use. Stop the engine and re-enable to try again.';

  @override
  String get phoneTawcUnavailable => 'tawcroot isn’t included in this build, or Android is below 10';

  @override
  String get phoneLaunchTawcroot => 'tawcroot';

  @override
  String get phoneTawcLaunchFailed => 'tawcroot failed to start';

  @override
  String get phoneTawcUnsupported =>
      'This start’s settings aren’t supported by tawcroot yet, compatible launch for now';

  @override
  String get phoneActualLaunchMode => 'Current launch';

  @override
  String get phoneLaunchNotObserved => 'Not running';

  @override
  String get phoneLastLaunchSelection => 'Last launch';

  @override
  String get phoneDirectRejectedReason => 'Fallback reason';

  @override
  String get phoneLaunchFailureReason => 'Last failure';

  @override
  String get phoneReturnCompatible => 'Use compatible launch';

  @override
  String get phoneLaunchDirect => 'Direct launch';

  @override
  String get phoneLaunchCompatible => 'Compatible launch';

  @override
  String get phoneDirectIncompatibleFiles => 'Plugin files not tidied yet, compatible launch for now';

  @override
  String get phoneDirectNotEnoughSpace => 'Not enough storage, compatible launch for now';

  @override
  String get phoneDirectMigrationFailed => 'File tidy-up unfinished, compatible launch for now';

  @override
  String get phoneDirectLaunchFailed => 'Direct launch failed';

  @override
  String get phoneLaunchStartFailed => 'Didn\'t finish starting';

  @override
  String phoneLaunchExited(String code) {
    return 'Exit code $code';
  }

  @override
  String get phoneDndManualConnect => 'Connect by port';

  @override
  String get phoneDndConnectPortLabel => 'Connection port';

  @override
  String get phoneDndConnectPortHint =>
      'Enter the port after the colon under “IP address & port” on the Wireless debugging home screen—not the pairing dialog’s port.';

  @override
  String get phonePreviewTitle => 'Live background preview';

  @override
  String get phonePreviewDescription => 'Captures frames only while visible, stays on-device, and is view-only.';

  @override
  String get phonePreviewOpen => 'View background screen';

  @override
  String phonePreviewTask(String taskId) {
    return 'Preview task $taskId';
  }

  @override
  String get phonePreviewInUse => 'Another task is being previewed';

  @override
  String get phonePreviewOff => 'The task ended or preview is off';

  @override
  String get phonePreviewUnavailable => 'Preview is unavailable or the screen is protected';

  @override
  String get phonePreviewWaiting => 'Waiting for a new background frame';

  @override
  String get phoneViewportTitle => 'Background viewport';

  @override
  String get phoneViewportDescription =>
      'Applies to the next new background screen (including after handoff); the current one stays unchanged. Does not force apps to rotate.';

  @override
  String get phoneViewportPortrait => 'Portrait';

  @override
  String get phoneViewportLandscape => 'Landscape';

  @override
  String get phoneResumeTask => 'Allow phone control again';

  @override
  String get phoneResumeTaskHint => 'Allows future phone actions in this chat without replaying finished ones.';

  @override
  String get phoneResumeTaskFailed => 'Could not resume. The previous action may still be finishing.';

  @override
  String phoneStoppedTask(int task) {
    return 'Phone task $task stopped';
  }

  @override
  String get phoneTaskDrainingHint => 'Waiting for the previous action and background screen cleanup to finish.';

  @override
  String get phoneTaskCleanupFailedHint => 'Background screen cleanup unconfirmed—phone control stays blocked.';

  @override
  String phoneFinishingTask(int task) {
    return 'Phone task $task is finishing';
  }

  @override
  String get phoneCleanupRetry => 'Retry cleanup';

  @override
  String get phoneCleanupRetryFailed => 'Previous background screen cleanup still unconfirmed—screen stays reserved.';

  @override
  String get phoneSelfCheckTitle => 'Check phone control';

  @override
  String get phoneOperatorModelTitle => 'Fast phone control';

  @override
  String get phoneOperatorModelHint =>
      'Pick a fast model to decide each phone step (lowest thinking) while your chat model sets the goal.\n\nIf your chat model is already fast, leaving this off is quicker.';

  @override
  String get phoneOperatorModelOff => 'Off';

  @override
  String get phoneOperatorModelOffDetail => 'The chat model operates the phone itself';

  @override
  String get phoneSelfCheckTechnicalDetails => 'Technical details';

  @override
  String get phoneLocalOcrSummary =>
      'On-device recognition; results may go to your model. The SDK collects usage statistics.';

  @override
  String get phoneLocalOcrPrivacyDetails => 'Privacy details';

  @override
  String get phoneSelfCheckPartial => 'Partial check — only observed items have results';

  @override
  String get phoneTraceSelfCheckScope =>
      'Reads the current screen locally 3 times and verifies each saved timing record by reading it back (no model called). Independent of the background self-check above.';

  @override
  String get phoneTraceSelfCheckTiming =>
      'T spans from batch start to actual read completion (excluding save/readback); Σ is the sum of the 3 read intervals; R = T − Σ.\n\nThe sum check passes only when intervals are complete, ordered, and R ≥ 0. Measured 0 ms stays zero; non-zero is checked separately.';

  @override
  String get phoneSelfCheckScope =>
      'Uses the active channel and a temporary display. App launch, text input, screenshots, OCR, and MAIN disturbance aren’t tested. Passing cleanup alone doesn’t prove display creation.';

  @override
  String get phoneSelfCheckStart => 'Start check';

  @override
  String get phoneSelfCheckCancel => 'Request cancellation';

  @override
  String get phoneSelfCheckRefresh => 'Refresh status';

  @override
  String get phoneSelfCheckSave => 'Save sanitized report';

  @override
  String get phoneSelfCheckSaving => 'Saving…';

  @override
  String get phoneSelfCheckSaved => 'Report saved to Downloads/DSH-Go';

  @override
  String get phoneSelfCheckSaveFailed => 'Could not save the report.';

  @override
  String get phoneSelfCheckReportHint =>
      'Exported only when you save. Contains fixed results only—no screenshots, recognized text, logs, account data, or run IDs.';

  @override
  String phoneSelfCheckRunState(String state) {
    String _temp0 = intl.Intl.selectLogic(state, {
      'idle': 'Not started',
      'running': 'Running partial check',
      'cleaning': 'Cleaning up (cancel won’t undo sent input)',
      'done': 'Check ended; see Technical details',
      'cancelled': 'Cancelled; observed actions stay recorded',
      'other': 'Status unavailable',
    });
    return '$_temp0';
  }

  @override
  String phoneSelfCheckStepState(String state) {
    String _temp0 = intl.Intl.selectLogic(state, {
      'not_run': 'Not run / no observation',
      'running': 'Running',
      'pass': 'Observed pass',
      'fail': 'Failed',
      'skipped': 'Skipped',
      'unknown': 'Unconfirmed',
      'cancelled': 'Cancelled',
      'other': 'Unconfirmed',
    });
    return '$_temp0';
  }

  @override
  String phoneSelfCheckStage(String stage) {
    String _temp0 = intl.Intl.selectLogic(stage, {
      'device': 'Device preconditions',
      'channel': 'Selected channel',
      'display': 'Temporary background display',
      'input_probe': 'Touch receiver',
      'launch': 'App launch',
      'tree': 'Accessibility tree',
      'tap': 'App button tap',
      'scroll': 'App scrolling',
      'back': 'App back action',
      'text_ascii': 'Fixed ASCII input',
      'text_zh': 'Fixed Chinese input',
      'capture': 'Local pattern capture',
      'continuity': 'Limited controlled refresh',
      'main': 'Limited MAIN observations',
      'ocr': 'Local OCR',
      'cleanup': 'Strict cleanup',
      'other': 'Unknown item',
    });
    return '$_temp0';
  }

  @override
  String phoneSelfCheckReason(String reason) {
    String _temp0 = intl.Intl.selectLogic(reason, {
      'busy': 'Phone or channel is busy.',
      'unsupported': 'Device or privileged peer doesn’t support this check.',
      'cancelled': 'Request was cancelled or expired.',
      'disabled': 'Phone control is off.',
      'locked': 'Device is locked.',
      'identity': 'Original run or channel identity changed.',
      'invalid': 'Request or result couldn’t be verified.',
      'display': 'Temporary display wasn’t confirmed.',
      'input': 'Input delivery wasn’t confirmed; sent input isn’t retried.',
      'cleanup': 'Resource cleanup unconfirmed. Reconnect the channel and check again.',
      'denied': 'The system denied this action.',
      'timeout': 'Timed out; sent work may still complete.',
      'unavailable': 'Local state or selected channel is unavailable.',
      'target_unavailable': 'Couldn’t verify the fixed target. Finish cleanup before restarting.',
      'target_changed': 'Original target changed. Continue cleanup only.',
      'target_cleanup': 'Target cleanup unconfirmed. Reconnect the channel and check again.',
      'target_main': 'Target appeared on MAIN; remaining steps stopped. Complete cleanup.',
      'target_readback': 'Fixed target count or text readback mismatched. Don’t retry—complete cleanup.',
      'tree_cleanup': 'Tree cleanup unconfirmed. Reconnect the channel and check again.',
      'target_launch': 'Target launch denied or unconfirmed. Check the device and complete cleanup.',
      'frame_unavailable': 'No usable local pattern frame captured. Complete cleanup before restarting.',
      'frame_mismatch': 'Captured frame didn’t match this target and stage. Complete cleanup.',
      'continuity': 'Limited controlled refresh unconfirmed (not a frame-rate result).',
      'main_changed': 'MAIN samples changed (may include user actions). Complete cleanup; cause isn’t established.',
      'main_unchanged': 'No change at these finite samples; disturbance between samples remains unknown.',
      'main_incomplete': 'MAIN samples are incomplete; cannot prove zero disturbance.',
      'not_installed': 'OCR isn’t included in this check and wasn’t tested.',
      'other': 'Received an unrecognized result.',
    });
    return '$_temp0';
  }

  @override
  String get phoneSelfCheckTargetScope =>
      'Uses a temporary display and fixed local target to check launch, accessibility tree, and one button tap (text, scrolling, screenshots, and OCR aren’t tested).\n\nMAIN records observed failures only—never a pass. Cleanup alone doesn’t prove display creation.';

  @override
  String get phoneSelfCheckProfileChoice => 'Choose the next check (does not change the report below)';

  @override
  String phoneSelfCheckProfile(String profile) {
    String _temp0 = intl.Intl.selectLogic(profile, {
      'probe_b': 'Input receiver check (B)',
      'target_c1': 'Fixed target check (C1)',
      'target_c2': 'Fixed input and frames (C2)',
      'other': 'Unknown profile',
    });
    return '$_temp0';
  }

  @override
  String phoneSelfCheckReportProfile(String profile) {
    String _temp0 = intl.Intl.selectLogic(profile, {
      'probe_b': 'Report profile: input receiver (B)',
      'target_c1': 'Report profile: fixed target (C1)',
      'target_c2': 'Report profile: fixed input and frames (C2)',
      'other': 'Report profile: unconfirmed',
    });
    return '$_temp0';
  }

  @override
  String get phoneSelfCheckTargetC2Scope =>
      'Uses a fixed local target to check launch, accessibility tree, one tap, ASCII/Chinese ACTION_SET_TEXT replace-and-readback, local pattern capture, and limited controlled refresh (not FPS or smoothness).\n\nFinite MAIN samples can’t prove zero disturbance between samples. OCR, touch probe, scrolling, and back aren’t tested; cleanup alone doesn’t prove display creation.';

  @override
  String phoneTaskWaiting(int taskId) {
    return 'Task $taskId · Waiting for resources';
  }

  @override
  String phoneTaskWaitingApp(String packageName, int seconds) {
    return 'Waiting for app $packageName · $seconds seconds elapsed.';
  }

  @override
  String phoneTaskWaitingUnknown(int seconds) {
    return 'Waiting for the interface (app identity unconfirmed) · $seconds seconds elapsed.';
  }

  @override
  String phoneTaskWaitingScreen(String screen, int seconds) {
    return 'Waiting for $screen · $seconds seconds elapsed.';
  }

  @override
  String get phoneTaskMainResource => 'the main screen';

  @override
  String get phoneTaskBackgroundResource => 'the background screen';

  @override
  String get phoneInterruptionTitle => 'Previous phone tasks did not confirm completion';

  @override
  String get phoneInterruptionLoading => 'Reading interrupted task records…';

  @override
  String get phoneInterruptionStorageError =>
      'Couldn’t save or read task records. Retry—this doesn’t mean background resources were freed.';

  @override
  String get phoneInterruptionCorrupt =>
      'Previous actions may already have run. Rebuilding only fixes this damaged record and replays nothing.';

  @override
  String get phoneInterruptionRebuild => 'Rebuild record';

  @override
  String get phoneInterruptionNoticeTitle => 'Last phone task was cut off';

  @override
  String get phoneInterruptionUnknownAction => 'Action not recorded';

  @override
  String phoneInterruptionHint(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other:
          '$count tasks hadn’t finished when the app closed (the latest is shown above), so their actions may already have happened. Check the apps they were using.',
      one: 'This task hadn’t finished when the app closed, so its action may already have happened. Check the app it was using.',
    );
    return '$_temp0\nPhone control still works. Clearing this record doesn’t redo anything.';
  }

  @override
  String get phoneInterruptionAcknowledge => 'Checked, keep using';

  @override
  String get phoneInterruptionRetry => 'Retry saving or reading';

  @override
  String get phoneInterruptionActionFailed => 'Task records are not confirmed yet. Please retry.';

  @override
  String get phoneLocalOcrTitle => 'Text recognition';

  @override
  String get phoneAutoDismissTitle => 'Close pop-ups automatically';

  @override
  String get phoneAutoDismissSummary =>
      'Auto-taps buttons like “Skip”, “Not now”, or “Got it” while waiting for pages—no model call needed.';

  @override
  String get phoneLocalOcrUnknown => 'This setting could not be read. Refresh and try again.';

  @override
  String get phoneLocalOcrDisclosure =>
      'Runs on-device—screenshots and text never go to Google. Google’s SDK collects usage stats like device model, app version, and latency.';

  @override
  String get phoneLocalOcrDetails =>
      'On by default. When off, OCR won’t load or initialize the SDK or start new runs (in-flight work may still finish). Remote QR pairing initializes the shared SDK independently without turning OCR on.\n\nScreenshots and recognized text may go to your configured model. Turning this off doesn’t uninstall the SDK or guarantee clearing or halting previously collected SDK stats.';

  @override
  String get phoneBackgroundParallelTitle => 'Background task limit';

  @override
  String phoneBackgroundParallelStatus(int configured, int effective, int held) {
    return 'Limit: $configured · Available: $effective · In use: $held';
  }

  @override
  String get phoneBackgroundParallelDescription =>
      'Lowering the limit keeps running tasks; new ones still wait for app and main-screen availability.';

  @override
  String phoneBackgroundParallelChoice(int limit) {
    return '$limit background task slots';
  }

  @override
  String get phoneBackgroundParallelOff => 'The background channel is off. Saving this preference does not turn it on.';

  @override
  String get phoneBackgroundParallelUnsupported => 'Background operation is unavailable on this device.';

  @override
  String get phoneBackgroundParallelConnection => 'A connection is required before a new background task can start.';

  @override
  String get phoneBackgroundParallelBusy =>
      'The background channel is being prepared or maintained. New tasks cannot start yet.';

  @override
  String get phoneGateRetest => 'Check this channel again';

  @override
  String get phoneBackgroundParallelSerial =>
      'This connection supports one background slot. Your preference remains saved.';

  @override
  String get phoneSkillBundlePublishedUnverified =>
      'The files were published, but full verification has not succeeded. Do not save again.';

  @override
  String get phoneSkillBundleUnknown =>
      'The save result is not confirmed. Files may already have been written. Do not save again.';

  @override
  String phoneSkillBundleRevision(String revision) {
    return 'Route revision: $revision';
  }

  @override
  String get phoneSkillReplayReview => 'Review phone route';

  @override
  String get phoneSkillReplaySourceChanged =>
      'Local session or connection changed. Re-select from your current local chat.';

  @override
  String get phoneSkillReplayUnavailable =>
      'This route can’t run in controlled mode on this phone, but still works as a regular skill template.';

  @override
  String get phoneSkillReplayConfirm => 'I have reviewed this route and the app selected for this use.';

  @override
  String get phoneSkillReplayToComposer => 'Insert into this conversation';

  @override
  String phoneSkillReplayStartText(String request) {
    return 'A phone route has been selected and reviewed locally. Call only mcp__phone__replay with $request. If unavailable or refused, hand back to the user/model; do not replay it as ordinary actions.';
  }

  @override
  String get phoneSkillReplayQueue => 'Send route (queue)';

  @override
  String get phoneSkillReplayQueued => 'Route message accepted or queued—not yet a sign of successful execution.';

  @override
  String get phoneSkillReplaySendUncertain => 'Route delivery unconfirmed; not auto-replayed. Check the original chat.';

  @override
  String get phoneIosServiceTitle => 'iOS automation service';

  @override
  String get phoneIosServiceHint =>
      'Starts on demand after approval and stops when done, clearing the system “Automation Running” banner.';

  @override
  String get phoneIosSetupHint => 'Keep LocalDevVPN connected. On first use, allow control for 30 minutes.';

  @override
  String get phoneIosReturnHint =>
      'Return to this conversation when the task finishes, then stop the phone-control service.';

  @override
  String get phoneIosNeedsSetup => 'Runner not ready. Verify the local engine and developer setup.';

  @override
  String get phoneGuardianExport => 'Export Root guardian module';

  @override
  String get phoneGuardianHint =>
      'KernelSU only. Keep the switch above off for initial setup. Install the exported ZIP in KernelSU, restart your phone and grant DSH Pocket root access before turning it on.';

  @override
  String get phoneGuardianMissing =>
      'This build has no guardian module. Install the full DSH Pocket APK with the module included.';

  @override
  String get phoneGuardianSaveFailed => 'Could not save the guardian module. Check storage permissions and free space.';

  @override
  String get phonePersonalRootStart => 'Use Root by default';

  @override
  String get phonePersonalRootHint =>
      'Home and App auto-start use Root. Failures are reported, never retried as an ordinary launch. Requires the fixed native supervisor; stops when the App process ends. Turn off to use the ordinary setting below; both switches off selects ordinary PRoot.';

  @override
  String get phonePersonalRootConfirm =>
      'Root takes precedence; the Direct option below is inactive. Turning Root off restores the ordinary launch setting. Turn Direct off as well to select PRoot.';

  @override
  String get phoneTaskResultReady => 'Task complete · View result';

  @override
  String get phoneTaskEndedResult => 'Task ended · View result';

  @override
  String get phoneBackgroundGuideTitle => 'Confirmations and return';

  @override
  String get phoneBackgroundGuideSubtitle => 'See confirmations and task results in time';

  @override
  String get phoneBackgroundGuideBody =>
      'When your approval is needed, a DSH Pocket card pops up; otherwise it sends a notification or switches back to the app.\n\nAllow phone-control notifications and pop-up alerts in system settings.';

  @override
  String get phoneBackgroundOemHint =>
      'In DSH Pocket\'s system permissions, allow “Display pop-up windows in the background” (if available; names vary by phone) so the app can return automatically.';

  @override
  String get phoneBackgroundReturnHint =>
      'If the app doesn\'t return when done, tap “Task complete · View result”. If notifications or background pop-ups are blocked, switch back to DSH Pocket manually.';

  @override
  String get phoneBackgroundGotIt => 'Got it';

  @override
  String get phoneBackgroundOpenSettings => 'Open system settings';

  @override
  String get phoneBackgroundNotificationBlocked => 'Allow pop-up alerts for phone-control notifications';

  @override
  String get phonePrivilegedUpgrade => 'This version doesn\'t support that privileged channel. Update DSH Pocket.';

  @override
  String get phonePrivilegedSui => 'Sui';

  @override
  String get phonePrivilegedRoot => 'Root';

  @override
  String get phonePrivilegedSuiDescription => 'Uses the Sui module interface; asks for permission only when you tap.';

  @override
  String get phonePrivilegedRootDescription =>
      'Works with Magisk, KernelSU, or APatch. Runs its first root command only after you pick it.';

  @override
  String get phonePrivilegedRootPrepare => 'Authorize root';

  @override
  String get phonePrivilegedRootUnchecked => 'Not checked';

  @override
  String get phonePrivilegedGrantRoot => 'Grant with root';

  @override
  String get phonePrivilegedGrantSui => 'Grant with Sui';

  @override
  String get phonePrivilegedGrantSuiPermission => 'Authorize Sui, then grant';

  @override
  String get phonePrivilegedSuggested => 'Suggested';

  @override
  String get phonePrivilegedRootRiskTitle => 'Give DSH Pocket root access?';

  @override
  String get phonePrivilegedRootRiskBody =>
      'Magisk, KernelSU, or APatch will prompt you. Once allowed, DSH Pocket runs its background service as root.\n\nIt auto-renews after a disconnect or restart only if “Keep root channel” is on.';

  @override
  String phoneKeepTitle(String mode) {
    String _temp0 = intl.Intl.selectLogic(mode, {
      'shizuku': 'Keep Shizuku channel',
      'sui': 'Keep Sui channel',
      'root': 'Keep root channel',
      'adb': 'Keep Direct ADB channel',
      'other': 'Keep this channel',
    });
    return '$_temp0';
  }

  @override
  String get phoneKeepRootDescription =>
      'After a drop, an app restart or a reboot, DSH Pocket asks your root manager again by itself. The manager still decides.';

  @override
  String get phoneKeepSharedDescription =>
      'After a drop, an app restart or a reboot, DSH Pocket reconnects with the permission it already has. It never asks for permission.';

  @override
  String get phoneKeepAdbDescription =>
      'After a drop, an app restart or a reboot, DSH Pocket reconnects over Wi‑Fi with the existing pairing. With the permission from “Restore accessibility automatically”, it also tries once to turn on wireless debugging.';

  @override
  String get phoneKeepRestoring => 'Reconnecting';

  @override
  String get phoneKeepWaiting => 'Waiting for the channel';

  @override
  String get phoneKeepWaitingService => 'Waiting for the service to run';

  @override
  String get phoneKeepWaitingPermission => 'Not authorized. Reconnects once you grant it.';

  @override
  String get phoneKeepWaitingNetwork => 'Waiting for Wi‑Fi';

  @override
  String get phoneKeepNotPaired => 'Not paired. Pair wireless debugging first.';

  @override
  String get phoneKeepFailed => 'Couldn’t reconnect. Tries again when you open the app or start a task.';

  @override
  String get phoneSkillsTitle => 'Phone skills';

  @override
  String get phoneSkillImport => 'Import a phone skill';

  @override
  String get phoneSkillImportHint => 'Choose a UTF-8 .md file';

  @override
  String get phoneSkillImportPreview => 'Import preview';

  @override
  String get phoneSkillImportPreviewHint => 'This is what will be saved. Importing does not run a phone task.';

  @override
  String get phoneSkillImportConfirm => 'Import skill';

  @override
  String get phoneSkillImportDone => 'Phone skill imported';

  @override
  String get phoneSkillImportExtension => 'Choose a .md file.';

  @override
  String get phoneSkillImportEncoding => 'The file is not valid UTF-8 text.';

  @override
  String get phoneSkillImportFileTooLarge => 'The file is too large. The limit is 96 KiB.';

  @override
  String get phoneSkillImportTextTooLong => 'The skill text is too long. The limit is 32,768 UTF-16 code units.';

  @override
  String get phoneSkillImportReadFailed => 'Could not read the file. Choose a file again.';

  @override
  String get phoneSkillImportInvalid => 'This is not a valid phone skill. Check the skill metadata and body format.';

  @override
  String get phoneSkillImportDuplicate =>
      'A skill with this name already exists and was not overwritten. Change the skill name in the file and import again.';

  @override
  String get phoneSkillImportCheckList =>
      'There was a problem saving. Check the list first to see if the skill was imported.';

  @override
  String get phoneSkillsSummaryNone => 'Things DSH gets done become skills here';

  @override
  String phoneSkillsSummary(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count skills learned',
      one: '1 skill learned',
    );
    return '$_temp0';
  }

  @override
  String phoneSkillsSummaryDrafts(int count, int drafts) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count skills', one: '1 skill');
    return '$_temp0 · $drafts to review';
  }

  @override
  String get phoneSkillsLearn => 'Learn from what DSH does';

  @override
  String get phoneSkillsLearnHint => 'Tasks that work out become drafts; DSH uses one only after you accept it';

  @override
  String get phoneSkillsLearnOffHint => 'While off, no new drafts; accepted skills still work';

  @override
  String get phoneSkillsTabMine => 'My skills';

  @override
  String phoneSkillsTabDrafts(int count) {
    return 'To review $count';
  }

  @override
  String get phoneSkillsTabDraftsNone => 'To review';

  @override
  String get phoneSkillsEmpty =>
      'No skills yet. When phone control gets something done, DSH drafts a skill for you to accept.';

  @override
  String get phoneSkillsDraftsEmpty => 'Nothing to review';

  @override
  String get phoneSkillsFootnote =>
      'A skill is a how-to note for DSH: next time it does the same kind of thing, it reads the note first. The more it\'s used, the better DSH gets.';

  @override
  String phoneSkillStateActive(int uses) {
    String _temp0 = intl.Intl.pluralLogic(
      uses,
      locale: localeName,
      other: 'In use · used $uses times',
      one: 'In use · used once',
    );
    return '$_temp0';
  }

  @override
  String get phoneSkillStateTrial => 'On trial · not proven yet';

  @override
  String get phoneSkillStateSuspended => 'Turned off';

  @override
  String get phoneSkillStateSuspendedMisses => 'Turned off · not working lately';

  @override
  String get phoneSkillSourceWritten => 'Added manually';

  @override
  String get phoneSkillUse => 'Use this skill';

  @override
  String get phoneSkillLearnedTitle => 'DSH learned a new way to do this';

  @override
  String phoneSkillUpdateTitle(String name) {
    return 'DSH wants to improve “$name”';
  }

  @override
  String get phoneSkillAccept => 'Accept';

  @override
  String get phoneSkillAcceptUpdate => 'Accept the change';

  @override
  String get phoneSkillEditDraft => 'Edit';

  @override
  String get phoneSkillDiscard => 'Discard';

  @override
  String get phoneSkillDiscarded => 'Draft discarded';

  @override
  String phoneSkillAccepted(String name) {
    return 'Accepted “$name”; it\'s on trial';
  }

  @override
  String get phoneSkillOpenSource => 'Open that chat';

  @override
  String get phoneSkillLegacyTitle => 'Saved earlier';

  @override
  String get phoneSkillLegacyHint => 'Templates from the old version. DSH doesn\'t use them; you can delete them';

  @override
  String get phoneSkillDelete => 'Delete skill';

  @override
  String phoneSkillDeleteTitle(String name) {
    return 'Delete “$name”?';
  }

  @override
  String get phoneSkillDeleteBody => 'DSH will stop using it.';

  @override
  String get phoneSkillRestore => 'Restore previous version';

  @override
  String get phoneSkillRestored => 'Previous version restored';

  @override
  String get phoneSkillUseInChat => 'Use in a chat';

  @override
  String get phoneSkillSaved => 'Saved';

  @override
  String get phoneSkillSectionEntry => 'Where to start';

  @override
  String get phoneSkillSectionSteps => 'Steps';

  @override
  String get phoneSkillSectionPitfalls => 'Watch out for';

  @override
  String get phoneSkillSectionSuccess => 'Done when';

  @override
  String get phoneSkillSectionHandoff => 'Stop and hand back when';

  @override
  String get phoneSkillFieldName => 'Name';

  @override
  String get phoneSkillFieldDescription => 'What it does';

  @override
  String get phoneSkillFieldWhen => 'When to use it';

  @override
  String get phoneSkillEditHint =>
      'Write specific names, numbers and text as <placeholder>; DSH fills them in from each request.';

  @override
  String get phoneSkillRecent => 'Recent runs';

  @override
  String get phoneSkillRecentNone => 'Not used yet';

  @override
  String get phoneSkillRecentOk => 'worked';

  @override
  String get phoneSkillRecentMiss => 'failed';

  @override
  String get phoneSkillRecentVoid => 'not counted';

  @override
  String get phoneSkillRecentSeparator => ', ';

  @override
  String get phoneSkillErrorChanged =>
      'The skill changed meanwhile, so this edit didn\'t overwrite it. Go back and look again.';

  @override
  String get phoneSkillErrorInvalid => 'A section is empty or malformed; fill in every section and save again.';

  @override
  String get phoneSkillErrorSensitive => 'It contains a password or code; remove it and save again.';

  @override
  String get phoneSkillErrorUnavailable => 'Phone skills are unavailable right now; try again later.';

  @override
  String phoneSkillPromoted(String name) {
    return '“$name” worked, so it\'s in regular use now';
  }

  @override
  String phoneSkillSuspended(String name) {
    return '“$name” hasn\'t been working, so it\'s turned off for now';
  }

  @override
  String get phoneSkillTurnOn => 'Turn on';

  @override
  String phoneSkillApps(String apps) {
    return 'For $apps';
  }

  @override
  String get phoneSkillUndo => 'Undo';

  @override
  String get searchKwPhoneSkills => 'skills, learn, habits, how-to, saved skills';

  @override
  String get phoneSkillScriptTitle => 'Replay script';

  @override
  String phoneSkillScriptStepCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count steps', one: '1 step');
    return '$_temp0';
  }

  @override
  String get phoneSkillScriptParameters => 'Parameters';

  @override
  String get phoneSkillScriptStepsTitle => 'Steps';

  @override
  String phoneSkillScriptParamFrom(String label) {
    return 'From the “$label” field';
  }

  @override
  String get phoneSkillScriptNote =>
      'This script was learned from a task you completed. A replay runs the steps in order on the phone and hands over to the model at the first step that doesn\'t match.';

  @override
  String get phoneSkillScriptRelearn =>
      'The app has been updated since. It will be relearned the next time a replay goes off track.';

  @override
  String phoneSkillStepOpen(String app) {
    return 'Open $app';
  }

  @override
  String phoneSkillStepTap(String target) {
    return 'Tap $target';
  }

  @override
  String phoneSkillStepLongPress(String target) {
    return 'Long-press $target';
  }

  @override
  String phoneSkillStepType(String target, String text) {
    return 'Type $text into $target';
  }

  @override
  String phoneSkillStepTypeFocused(String text) {
    return 'Type $text';
  }

  @override
  String get phoneSkillStepSubmit => ' and submit';

  @override
  String phoneSkillStepScroll(String dir) {
    return 'Scroll $dir';
  }

  @override
  String phoneSkillStepKey(String key) {
    return 'Press $key';
  }

  @override
  String phoneSkillStepWait(String condition) {
    return 'Wait until $condition';
  }

  @override
  String phoneSkillStepCollect(String target) {
    return 'Collect the items in $target';
  }

  @override
  String phoneSkillStepCollectUntil(String target, String until) {
    return 'Collect the items in $target until $until appears';
  }

  @override
  String get phoneSkillStepRead => 'Read the screen';

  @override
  String get phoneSkillStepOptional => ' (if present)';

  @override
  String phoneSkillStepExpect(String condition) {
    return 'Then: $condition';
  }

  @override
  String phoneSkillConditionExists(String target) {
    return '$target appears';
  }

  @override
  String phoneSkillConditionGone(String target) {
    return '$target disappears';
  }

  @override
  String phoneSkillConditionApp(String app) {
    return '$app is open';
  }

  @override
  String get phoneSkillConditionChanged => 'the screen changes';

  @override
  String phoneSkillConditionTextEquals(String target, String text) {
    return '$target shows $text';
  }

  @override
  String get phoneSkillConditionOr => ' or ';

  @override
  String get phoneSkillConditionAnd => ' and ';

  @override
  String phoneSkillQuoted(String text) {
    return '“$text”';
  }

  @override
  String get phoneSkillTargetAny => 'a control';

  @override
  String get phoneSkillTargetFocused => 'the focused field';

  @override
  String phoneSkillTargetWithin(String target, String container) {
    return '$target in $container';
  }

  @override
  String phoneSkillTargetIndex(String target, int n) {
    return '$target #$n';
  }

  @override
  String get phoneSkillRoleButton => 'button';

  @override
  String get phoneSkillRoleInput => 'text field';

  @override
  String get phoneSkillRoleList => 'list';

  @override
  String get phoneSkillRoleTab => 'tab';

  @override
  String get phoneSkillRoleSwitch => 'switch';

  @override
  String get phoneSkillRoleCheckbox => 'checkbox';

  @override
  String get phoneSkillRoleImage => 'image';

  @override
  String get phoneSkillRoleLink => 'link';

  @override
  String get phoneSkillDirUp => 'up';

  @override
  String get phoneSkillDirDown => 'down';

  @override
  String get phoneSkillDirLeft => 'left';

  @override
  String get phoneSkillDirRight => 'right';

  @override
  String get phoneSkillKeyBack => 'Back';

  @override
  String get phoneSkillKeyHome => 'Home';

  @override
  String get phoneSkillKeyEnter => 'Enter';

  @override
  String phoneSkillConditionGroup(String text) {
    return '($text)';
  }

  @override
  String phoneSkillStepPageCap(int pages) {
    String _temp0 = intl.Intl.pluralLogic(
      pages,
      locale: localeName,
      other: ', up to $pages pages',
      one: ', up to 1 page',
    );
    return '$_temp0';
  }

  @override
  String phoneSkillStepScrollIn(String target, String dir) {
    return 'Scroll $dir in $target';
  }

  @override
  String get phoneSkillScriptRemove => 'Stop replaying';

  @override
  String get phoneSkillScriptRemoveTitle => 'Stop replaying this skill?';

  @override
  String get phoneSkillScriptRemoveBody =>
      'The script is removed and the skill stays; the model will do it step by step. To bring it back, use Restore previous version on the skill page.';

  @override
  String get phoneSkillScriptRemoveConfirm => 'Stop replaying';

  @override
  String get phoneSkillScriptRemoved => 'The model will now do it step by step';

  @override
  String get phoneSkillScriptRenameTitle => 'Parameter name';

  @override
  String get phoneSkillScriptRenameHint => 'The model passes the value under this name when replaying';

  @override
  String get phoneSkillScriptRenamed => 'Renamed';

  @override
  String get phoneSkillScriptGone => 'This skill no longer has a replay script.';

  @override
  String get phoneModeTitle => 'How DSH confirms';

  @override
  String get phoneModeMessage => 'You can change this in Settings anytime';

  @override
  String get phoneModeAsk => 'Ask me at key steps';

  @override
  String get phoneModeAskHint => 'Before a new app, sending, deleting or paying';

  @override
  String get phoneModeAuto => 'Fully automatic';

  @override
  String get phoneModeAutoHint => 'Never asks, never interrupts';

  @override
  String get phoneModeAutoNoteTitle => 'These stay with you';

  @override
  String get phoneModeAutoNote =>
      'System settings and permission pages, passwords and verification codes, and DSH Pocket itself stay with you. Banking and payment apps are off limits by default; you can change that in Settings.';

  @override
  String get phoneModeAutoUnlockNote =>
      'To let AI handle system settings, passwords and the like, turn it on in Settings › Phone control › Lift limits.';

  @override
  String get phoneModeConfirmAuto => 'Go fully automatic';

  @override
  String get phoneYoursTitle => 'These stay with you';

  @override
  String get phoneYoursSystem => 'System settings and permission pages';

  @override
  String get phoneYoursSecrets => 'Passwords and verification codes';

  @override
  String get phoneYoursOwnApp => 'DSH Pocket itself';

  @override
  String get phoneYoursDenyList => 'Apps set to Hands off in App rules, banking and payment by default';

  @override
  String get phoneUnlockTitle => 'Lift limits';

  @override
  String get phoneUnlockSubtitle => 'Let AI do what’s yours by default';

  @override
  String get phoneUnlockSystem => 'System settings';

  @override
  String get phoneUnlockSystemHint => 'Permissions, installers, security center, notifications';

  @override
  String get phoneUnlockSecrets => 'Passwords and codes';

  @override
  String get phoneUnlockSecretsHint => 'Fill in passwords, verification and payment codes';

  @override
  String get phoneUnlockOwnApp => 'DSH Pocket itself';

  @override
  String get phoneUnlockOwnAppHint => 'Read and open DSH Pocket’s screens';

  @override
  String get phoneUnlockBusy => 'Can’t turn on while a task is running';

  @override
  String get phoneUnlockFootnote => 'Once on, the consequences are yours. Turn on only when needed, and off when done.';

  @override
  String get phoneUnlockBanks => 'Banking and payment apps';

  @override
  String get phoneUnlockBanksHint => 'Change in App rules';

  @override
  String get phoneUnlockNone => 'None on';

  @override
  String phoneUnlockCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count on', one: '1 on');
    return '$_temp0';
  }

  @override
  String get phoneUnlockedBadge => 'Limits lifted';

  @override
  String get phoneUnlockConfirmSystemTitle => 'Let AI operate system settings?';

  @override
  String get phoneUnlockConfirmSecretsTitle => 'Let AI fill in passwords and codes?';

  @override
  String get phoneUnlockConfirmOwnAppTitle => 'Let AI read DSH Pocket itself?';

  @override
  String get phoneUnlockCanTitle => 'Once on, AI can';

  @override
  String get phoneUnlockRiskTitle => 'What could go wrong';

  @override
  String get phoneUnlockDisclaimerTitle => 'Disclaimer';

  @override
  String get phoneUnlockSystemCan1 =>
      'Open and change system settings, including permissions, accessibility and developer options';

  @override
  String get phoneUnlockSystemCan2 => 'Install, update or uninstall apps in the installer';

  @override
  String get phoneUnlockSystemCan3 =>
      'Tap in the security center and the notification shade, including buttons on notifications';

  @override
  String get phoneUnlockSystemRisk1 =>
      'Malicious instructions in a web page, message or file could lead AI to turn off protections, grant permissions to other apps or install apps';

  @override
  String get phoneUnlockSystemRisk2 => 'Network, account or security settings changed by mistake are yours to restore';

  @override
  String get phoneUnlockSecretsCan1 => 'Type into password, verification-code and payment-code fields';

  @override
  String get phoneUnlockSecretsCan2 => 'Use codes it sees in chats, texts or notifications to sign in or verify';

  @override
  String get phoneUnlockSecretsCan3 => 'The action log shows •••• and never what was typed';

  @override
  String get phoneUnlockSecretsRisk1 =>
      'Malicious instructions could lead AI to enter a code somewhere else, letting someone into your account';

  @override
  String get phoneUnlockSecretsRisk2 => 'It could complete a payment or transfer you didn’t intend';

  @override
  String get phoneUnlockOwnAppCan1 => 'Open DSH Pocket’s pages; tapping and typing stay blocked';

  @override
  String get phoneUnlockOwnAppCan2 => 'Read conversations and settings on DSH Pocket’s screens';

  @override
  String get phoneUnlockOwnAppRisk1 => 'Text on these screens could carry instructions that mislead the AI';

  @override
  String get phoneUnlockOwnAppRisk2 => 'What’s on these screens is sent to the model';

  @override
  String get phoneUnlockDisclaimer1 => 'Once on, AI can do the above without anyone confirming.';

  @override
  String get phoneUnlockDisclaimer2 => 'AI can be misled by content in web pages, messages or files.';

  @override
  String get phoneUnlockDisclaimer3 =>
      'Any resulting loss to your accounts, money, data or device is yours to bear. DSH Pocket and its developers accept no liability.';

  @override
  String get phoneUnlockDisclaimer4 => 'Turn it on only when you need it, and off when you’re done.';

  @override
  String get phoneUnlockDisclaimer5 =>
      'We advise against turning it on for a device that holds payment or banking details.';

  @override
  String get phoneUnlockHold => 'I understand the risks, turn on';

  @override
  String get phoneUnlockHoldHint => 'Press and hold for about 1.5 seconds';

  @override
  String phoneUnlockOnNotice(String name) {
    return '“$name” is on';
  }

  @override
  String phoneUnlockOffNotice(String name) {
    return '“$name” is off';
  }

  @override
  String get searchKwPhoneUnlock => 'lift limits,unlock,passwords,codes,system settings,itself,risk,disclaimer';

  @override
  String get piConfigUnconfirmed => 'Pi did not confirm the model or thinking level. Refresh and check before sending.';

  @override
  String get piThinkingOffOnly =>
      'Pi offers only Off. If your custom model supports thinking, select it in the channel’s advanced settings, save and start a new session.';

  @override
  String get channelPiReasoning => 'Pi thinking models';

  @override
  String get channelPiReasoningHint =>
      'Check only models that support thinking. Applies to new Pi sessions after saving.';

  @override
  String get channelPiReasoningEmpty => 'Add models above first.';

  @override
  String get channelPiReasoningSearch => 'Filter models';

  @override
  String channelPiReasoningCount(int selected, int total) {
    return '$selected / $total';
  }

  @override
  String get pluginConfigUnsaved => 'Unsaved';

  @override
  String get pluginConfigSecretSet => 'Set';

  @override
  String get pluginConfigAdvanced => 'Advanced';

  @override
  String get pluginConfigSearchHint => 'Search settings';

  @override
  String get pluginConfigNoMatch => 'No matching settings';

  @override
  String get pluginConfigOpenWeb => 'Set up on the web';

  @override
  String get pluginConfigOpenWebHint => 'The plugin\'s own page';

  @override
  String get pluginConfigResetAll => 'Reset all to defaults';

  @override
  String get pluginConfigResetAllTitle => 'Reset all to defaults?';

  @override
  String get pluginConfigReset => 'Reset';

  @override
  String pluginConfigChanges(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count changes', one: '1 change');
    return '$_temp0';
  }

  @override
  String get pluginConfigAppliesOnReload => 'Saving reloads the plugin';

  @override
  String get pluginConfigSaving => 'Saving…';

  @override
  String get pluginConfigReloading => 'Reloading…';

  @override
  String get pluginConfigApplied => 'Applied';

  @override
  String get pluginConfigFailed => 'Didn\'t take effect';

  @override
  String get pluginConfigRestored => 'Previous settings restored';

  @override
  String get pluginConfigStopped => 'Didn\'t take effect, and the previous settings couldn\'t be restored';

  @override
  String get pluginConfigRestore => 'Restore';

  @override
  String get pluginConfigDiscard => 'Discard';

  @override
  String get pluginConfigNotStarted => 'The plugin didn\'t start';

  @override
  String get pluginConfigNone => 'Nothing to set';

  @override
  String get pluginConfigInvalidOperation => 'This change can\'t be applied';

  @override
  String get pluginConfigGone => 'The plugin is no longer running. Refreshed.';

  @override
  String get pluginConfigUnknown => 'Connection lost. Settings reloaded.';

  @override
  String get pluginConfigUnsupported => 'Can\'t be set here yet';

  @override
  String get pluginConfigSecretUnbound => 'Needs plugin support';

  @override
  String get pluginConfigListFailed => 'Couldn\'t read the plugin list. Try again later.';

  @override
  String get pluginConfigListUpdating => 'The plugin list is updating. Try again in a moment.';

  @override
  String get pluginConfigFixed => 'Set by configuration file';

  @override
  String get pluginConfigFixedNote => 'Set by a configuration file. View only here.';

  @override
  String get pluginConfigReadOnly => 'Read-only';

  @override
  String pluginConfigEntryTitle(String bundle, String entry) {
    return '$bundle · $entry';
  }

  @override
  String get pluginConfigNameSpeechToText => 'Speech recognition';

  @override
  String get pluginConfigNameSenseVoice => 'SenseVoice recognition';

  @override
  String get pluginConfigNameSpeechApi => 'Transcription API';

  @override
  String get pluginConfigNameTranslator => 'Translation service';

  @override
  String get pluginConfigNameSessionIndex => 'Session index';

  @override
  String get pluginConfigNameSessionSearchTool => 'Session search tool';

  @override
  String get pluginConfigNameTerminalService => 'Terminal service';

  @override
  String get pluginConfigNameTerminalBash => 'Bash terminal';

  @override
  String get pluginConfigNameTerminalPwsh => 'PowerShell terminal';

  @override
  String get pluginConfigNameTerminalTools => 'Terminal tools';

  @override
  String get pluginConfigNameWorktree => 'Worktree manager';

  @override
  String get pluginConfigNameWorktreeTools => 'Worktree tools';

  @override
  String get pluginConfigNameRalphWorkflow => 'Workflow engine';

  @override
  String get pluginConfigNameRalphTools => 'Ralph tools';

  @override
  String get plugInputRequired => 'Complete this field';

  @override
  String get plugInputInvalidValue => 'Invalid value';

  @override
  String get plugInputNumber => 'Enter a valid number';

  @override
  String plugInputBounds(String min, String max) {
    return 'Enter a value from $min to $max';
  }

  @override
  String plugInputLength(int min, int max) {
    return 'Use $min–$max characters';
  }

  @override
  String get plugInputPattern => 'Check the format';

  @override
  String get plugInputDate => 'Choose a valid date';

  @override
  String get plugInputTime => 'Choose a valid time';

  @override
  String get plugInputUnavailable => 'This component is not supported here';

  @override
  String get plugInputNoPassword => 'Plugins cannot use password fields';

  @override
  String get plugInputBadBinding => 'Input binding must be a field path under data';

  @override
  String get plugInputDuplicateBinding => 'Each field can bind to only one input';

  @override
  String get plugInputNamedPattern => 'Use a built-in validation pattern';

  @override
  String get plugInputNestedForm => 'Forms cannot be nested';

  @override
  String get plugInputSubmitMissing => 'Form needs a submit action';

  @override
  String get plugInputTooLarge => 'Too much content. Shorten it and try again';

  @override
  String get plugInputCheckFields => 'Check the highlighted fields';

  @override
  String get plugInputFailed => 'Not saved. Try again';

  @override
  String get plugInputSubmit => 'Save';

  @override
  String get plugInputChoose => 'Choose';

  @override
  String get plugInputPrevious => 'Previous';

  @override
  String get plugInputNext => 'Next';

  @override
  String plugInputDecrease(String label) {
    return 'Decrease $label';
  }

  @override
  String plugInputIncrease(String label) {
    return 'Increase $label';
  }

  @override
  String plugInputRating(String label, int value, int max) {
    return '$label: $value out of $max';
  }

  @override
  String get plugInputFormula => 'Invalid formula or formula limit exceeded';

  @override
  String get plugInputDatePicker => 'Plugin date';

  @override
  String get plugInputTimePicker => 'Plugin time';

  @override
  String get plugInputChoices => 'Plugin choices';

  @override
  String get plugInputGestureRequired => 'This effect requires a user tap';

  @override
  String get seamsTitle => 'In-app interface';

  @override
  String get seamsOverlay => 'Chat overlay';

  @override
  String get seamsOverlayNote => 'Stays over the chat and yields when memory is tight';

  @override
  String get seamsSidebarPage => 'Sidebar entry';

  @override
  String get seamsSettingsPage => 'Plugin settings page';

  @override
  String get seamsDetailPage => 'Plugin detail extension';

  @override
  String get pluginsOperationHostChanged => 'Host changed — nothing was done';

  @override
  String get pluginsPocketUpdate => 'Update to bundled version';

  @override
  String get pluginsPocketUpdateHelp =>
      'This profile uses pnpm. Review the command and press Enter to update this plugin and its lockfile online without uninstalling first. After success, let tasks finish before restarting the local engine.';

  @override
  String get pluginsReloadLocal => 'Restart engine to reload';

  @override
  String get pluginsReloadInterrupts => 'Interrupts running tasks';

  @override
  String pluginsReloadConfirm(String name) {
    return 'Reload “$name”?';
  }

  @override
  String get pluginsReloadExplanation =>
      'This restarts the local engine and reloads plugins. Running tasks will be interrupted.';

  @override
  String get pluginsReloadProceed => 'Restart and reload';

  @override
  String get pluginsReloadRequested => 'Engine restart requested';

  @override
  String get pluginsReloadChanged => 'The host or plugin state changed. Try again.';

  @override
  String get pluginsReloadFailed => 'Couldn’t restart the engine. Check its logs.';

  @override
  String get pluginsFile => 'File';

  @override
  String get pluginsChat => 'Chat';

  @override
  String get pluginsImage => 'Image';

  @override
  String get pluginsNamespaceDefaultModel => 'Default model';

  @override
  String get pluginsNamespaceDefaultPreset => 'Default preset';

  @override
  String get pluginsNamespaceAgent => 'Agent';

  @override
  String get pluginsNamespaceSubagent => 'Subagent';

  @override
  String get pluginsNamespaceSubagentModels => 'Subagent models';

  @override
  String get pluginsNamespaceDeepSeekModel => 'DeepSeek model';

  @override
  String get pluginsNamespaceAccountModel => 'DeepSeek account model';

  @override
  String get pluginsNamespaceCustomModels => 'Custom model service';

  @override
  String get pluginsNamespaceNetwork => 'Internet access';

  @override
  String get pluginsNamespaceWebSearch => 'Web search';

  @override
  String get pluginsNamespaceSearchApi => 'Web search API';

  @override
  String get pluginsNamespaceCommands => 'Command execution';

  @override
  String get pluginsNamespacePermissions => 'Permissions';

  @override
  String get pluginsNamespaceChatLog => 'Chat log';

  @override
  String get pluginsNamespaceThinkingTranslation => 'Thinking translation';

  @override
  String get pluginsNamespaceTranslation => 'Translation';

  @override
  String get pluginsNamespaceLanguage => 'Language';

  @override
  String get pluginsNamespaceWebAppearance => 'Web appearance';

  @override
  String get pluginsNamespaceWebChat => 'Web chat';

  @override
  String get pluginsNamespaceWebInput => 'Web input';

  @override
  String get pluginsNamespaceWebSettings => 'Web settings';

  @override
  String get pluginsNamespaceWebGeneral => 'Web general';

  @override
  String get pluginsNamespaceAutoReview => 'Auto review';

  @override
  String get pluginsNamespaceAgentTeam => 'Agent team';

  @override
  String get pluginsNamespaceVoiceInput => 'Voice input';

  @override
  String get pluginsOfficialPlugin => 'Official plugin';

  @override
  String get pluginsLocalUnshareable => 'Installed locally, can’t share';

  @override
  String pluginsIncludesPresets(String names) {
    return 'Includes presets “$names”';
  }

  @override
  String get pluginsSecretsUnshareable => 'Contains secrets, can’t share';

  @override
  String pluginsLineCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count lines', one: '1 line');
    return '$_temp0';
  }

  @override
  String get pluginsEmptyValue => 'Empty';

  @override
  String get pluginsOnValue => 'On';

  @override
  String get pluginsOffValue => 'Off';

  @override
  String get pluginsOfficialUnavailable => 'This host doesn’t have this official plugin';

  @override
  String get pluginsEnabled => 'Enabled';

  @override
  String get pluginsVersionMismatch => 'Version differs from the shared version';

  @override
  String get pluginsCurrentVersion => 'Current version';

  @override
  String get pluginsNewVersion => 'New version';

  @override
  String pluginsAddedWith(String title) {
    return 'Added with “$title”';
  }

  @override
  String pluginsApplyAfterInstall(String detail) {
    return 'Apply after installing plugins · $detail';
  }

  @override
  String get pluginsSettingsReadFailed => 'Couldn’t read this host’s settings';

  @override
  String get pluginsSettingUnavailable => 'This host doesn’t have this setting';

  @override
  String get pluginsSettingsReadOnly => 'This host’s settings are read-only';

  @override
  String get pluginsImportLocal => 'Import from local file';

  @override
  String pluginsImportLocalConfirm(String name, String version) {
    return 'Package: $name · Version: $version\n\nCode runs in this phone’s local engine. Only install packages you trust.';
  }

  @override
  String get pluginsImportLocalInvalid => 'Choose a .tgz DSH plugin built with npm pack.';

  @override
  String get pluginsImportLocalTooLarge => 'Package too large: max 32 MB compressed, 128 MB unpacked.';

  @override
  String get pluginsImportLocalReadFailed => 'Couldn’t read or save the package. Pick the file again.';

  @override
  String get pluginsImportLocalOnly => 'Can only import to this phone';

  @override
  String get pluginsReplaceSkill => 'Replace skill with the same name';

  @override
  String get pluginsReplaceContent => 'Replace existing content';

  @override
  String get pluginsSafeModeInstallBlocked => 'Can’t install plugins in Safe mode';

  @override
  String get pluginsHostInstallBlocked => 'Can’t install plugins on this host from here';

  @override
  String get pluginsInstallFailed => 'Installation failed';

  @override
  String get pluginsAfterRestart => 'Takes effect after restart';

  @override
  String get pluginsPhoneSkillNotCarried =>
      'Files imported. Phone skills don’t carry over; this phone has to learn it again';

  @override
  String get pluginsSettingsChanged => 'Settings just changed';

  @override
  String get pluginsWriteFailed => 'Couldn’t write';

  @override
  String get pluginsHostUnreachable => 'Can’t reach the host';

  @override
  String get pluginsFileWriteFailed => 'Couldn’t write the file';

  @override
  String get pluginsProfileTitle => 'DSH Pocket settings';

  @override
  String get pluginsGistTokenInvalid => 'GitHub token is invalid or lacks Gist permission';

  @override
  String pluginsGistCreateHttpFailed(int status) {
    return 'Couldn’t create Gist (HTTP $status)';
  }

  @override
  String get pluginsGistCreateFailed => 'Couldn’t create Gist';

  @override
  String get pluginsGitHubUnreachable => 'Can’t reach GitHub';

  @override
  String get pluginsGitHubTimeout => 'Connection to GitHub timed out';

  @override
  String get pluginsGistNotFound => 'Gist not found';

  @override
  String get pluginsGistNoProfile => 'This Gist has no settings to import';

  @override
  String get pluginsGistReadFailed => 'Couldn’t read Gist';

  @override
  String get pluginsListReadFailed => 'Couldn’t read the plugin list';

  @override
  String get pluginsReadingPlugins => 'Reading plugins…';

  @override
  String get pluginsDshOfficial => 'DSH official';

  @override
  String get pluginsOfficialToggleOnly =>
      'Official components can only be toggled, and apply to all chats on this host';

  @override
  String get pluginsOfficial => 'Official';

  @override
  String get pluginsNoThirdParty => 'No third-party plugins yet';

  @override
  String get pluginsPluginsDescription => 'Add tools, memory, and models to DSH';

  @override
  String get pluginsBrowseMarket => 'Browse plugins';

  @override
  String get pluginsLoading => 'Loading';

  @override
  String get pluginsIslandOpening => 'Opening plugin page…';

  @override
  String get pluginsIslandWaiting => 'Still waiting for the plugin to respond…';

  @override
  String get pluginsIslandFailed => 'The plugin page didn’t load. Try again or open it in the web app.';

  @override
  String get pluginsIslandClosed => 'Plugin interface closed';

  @override
  String get pluginsReopen => 'Reopen';

  @override
  String pluginsOpenBrowserHost(String host) {
    return 'Open $host in your browser?';
  }

  @override
  String get pluginsSearch => 'Search plugins';

  @override
  String get pluginsMarketLoading => 'Loading plugin directory…';

  @override
  String get pluginsMarketLoadFailed => 'Couldn’t open the plugin directory';

  @override
  String get pluginsMarketInvalid => 'Invalid directory format';

  @override
  String get pluginsAll => 'All';

  @override
  String pluginsMarketCount(int count, String source) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count plugins', one: '1 plugin');
    return '$_temp0 · from $source';
  }

  @override
  String get pluginsHideWeb => 'Hide Web plugins';

  @override
  String pluginsShowWebCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Show $count Web plugins',
      one: 'Show 1 Web plugin',
    );
    return '$_temp0';
  }

  @override
  String get pluginsNoCategoryPlugins => 'No plugins in this category';

  @override
  String pluginsNoSearchResults(String query) {
    return 'No results for “$query”';
  }

  @override
  String pluginsFailureDetails(String title) {
    return '$title · Tap to view';
  }

  @override
  String get pluginsFeatured => 'Recommended';

  @override
  String pluginsInstalledRemoteRestart(String name, String host) {
    return 'Installed “$name”. Restart DSH on $host to apply.';
  }

  @override
  String pluginsInstalledNamed(String name) {
    return 'Installed “$name”';
  }

  @override
  String get pluginsInstallCancelled => 'Installation cancelled';

  @override
  String pluginsInstallFailureNamed(String name, String reason) {
    return '“$name” $reason';
  }

  @override
  String get pluginsRestartRequired => 'Engine restart needed';

  @override
  String pluginsRestartExplanation(String name) {
    return 'Restart the engine to apply “$name”. Any active reply will stop.';
  }

  @override
  String get pluginsRestartEngine => 'Restart engine';

  @override
  String get pluginsAllowBuildScripts => 'Allow build scripts?';

  @override
  String get pluginsBuildScriptPackages => 'These packages run scripts during installation:';

  @override
  String pluginsBuildScriptWarning(String host) {
    return 'Scripts run with DSH’s permissions on $host and can read/write files or access the network.\n\nAllow only if you trust this plugin.';
  }

  @override
  String get pluginsThisDevice => 'This device';

  @override
  String get pluginsAllowRetry => 'Allow and retry';

  @override
  String pluginsUpdateNamed(String name) {
    return 'Update “$name”?';
  }

  @override
  String pluginsUninstallNamed(String title) {
    return 'Uninstall “$title”?';
  }

  @override
  String pluginsUninstallExplanation(String host) {
    return 'Removes the plugin from $host. Its data and settings stay.';
  }

  @override
  String get pluginsThisHost => 'This host';

  @override
  String get pluginsUninstall => 'Uninstall';

  @override
  String pluginsUninstalledNamed(String title) {
    return 'Uninstalled “$title”';
  }

  @override
  String get pluginsRestartNow => 'Restart now';

  @override
  String get pluginsUninstallFailed => 'Couldn’t uninstall';

  @override
  String get pluginsThatComputer => 'That computer';

  @override
  String get pluginsCommandAfterInstall => 'After installing, restart DSH on that computer, then refresh here';

  @override
  String get pluginsError => 'Error';

  @override
  String get pluginsInventoryTitle => 'Plugin inventory';

  @override
  String get pluginsGlobalPlugins => 'Global plugins';

  @override
  String get pluginsAgentPresets => 'Agent presets';

  @override
  String get pluginsInventoryReadFailed => 'Couldn’t read the plugin inventory';

  @override
  String pluginsComponentCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count components', one: '1 component');
    return '$_temp0';
  }

  @override
  String pluginsEnabledCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count enabled', one: '1 enabled');
    return '$_temp0';
  }

  @override
  String pluginsErrorCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count errors', one: '1 error');
    return '$_temp0';
  }

  @override
  String get pluginsNoPlugins => 'No plugins';

  @override
  String get pluginsNoMatchingPlugins => 'No matching plugins';

  @override
  String get pluginsPresetLoadFailed => 'Couldn’t load this preset';

  @override
  String get pluginsPresetNoPlugins => 'This preset has no plugins';

  @override
  String get pluginsStandard => 'Standard';

  @override
  String get pluginsMinimal => 'Minimal';

  @override
  String pluginsDefaultPresetName(String name) {
    return '$name (default)';
  }

  @override
  String get pluginsSystemComponents => 'System components';

  @override
  String pluginsCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count items', one: '1 item');
    return '$_temp0';
  }

  @override
  String get pluginsSource => 'Source';

  @override
  String get pluginsDisableCondition => 'Disabled when';

  @override
  String get pluginsProvidedByPreset => 'Provided by preset';

  @override
  String get pluginsDetailsTitle => 'Plugin details';

  @override
  String pluginsPackageInfoError(String error) {
    return 'Invalid package info: $error';
  }

  @override
  String get pluginsInstalling => 'Installing';

  @override
  String get pluginsGet => 'Get';

  @override
  String get pluginsLoadingCannotCancel => 'Loading the plugin. This step can’t be cancelled.';

  @override
  String get pluginsInstallDuration => 'Takes a minute or two. You can leave this page.';

  @override
  String get pluginsViewInstallLogs => 'View install logs';

  @override
  String get pluginsViewDetails => 'View details';

  @override
  String get pluginsCopyCommand => 'Copy command';

  @override
  String get pluginsCommandCopied => 'Command copied';

  @override
  String get pluginsMissingFiles => 'Plugin files are missing. Reinstall to fix.';

  @override
  String get pluginsNotDshPlugin => 'Not a DSH plugin, can’t load';

  @override
  String get pluginsIncompatible => 'Incompatible with this DSH version, not loaded';

  @override
  String pluginsRequiresDshVersion(String requiredVersion, String currentVersion) {
    return 'Requires DSH $requiredVersion, currently $currentVersion, not loaded';
  }

  @override
  String pluginsLoadFailure(String reason) {
    return 'Couldn’t load: $reason';
  }

  @override
  String get pluginsUnknownReason => 'Unknown reason';

  @override
  String pluginsBundleProblem(String reason) {
    return 'Problem: $reason';
  }

  @override
  String pluginsRefreshFailure(String reason) {
    return 'Couldn’t refresh: $reason';
  }

  @override
  String get pluginsTitle => 'Plugins';

  @override
  String get pluginsRefresh => 'Refresh';

  @override
  String get pluginsMarketTitle => 'Plugin market';

  @override
  String get pluginsConnectToManage => 'Connect to the engine to manage plugins';

  @override
  String get pluginsSafeModeOperationsBlocked => 'Can’t install or uninstall plugins in Safe mode';

  @override
  String pluginsRelayToggleOnly(String host) {
    return '$host · Relay only supports turning plugins on or off. Install on that computer.';
  }

  @override
  String get pluginsInstallThisPhone => 'Install to: This phone';

  @override
  String pluginsInstallHost(String host) {
    return 'Install to: $host';
  }

  @override
  String get pluginsOfflineDescription =>
      'Installed plugins appear when the engine is running. You can browse the market now.';

  @override
  String get pluginsIconChanged => 'Icon selected. Return to your home screen to see the change.';

  @override
  String get pluginsIconChangeFailed => 'Couldn’t change the icon. Try again later.';

  @override
  String get pluginsTheme => 'Theme';

  @override
  String get pluginsAppearance => 'Appearance';

  @override
  String get pluginsColors => 'Colors';

  @override
  String get pluginsFeatureIcons => 'Feature icons';

  @override
  String get pluginsAppIcon => 'App icon';

  @override
  String get pluginsPet => 'Pet';

  @override
  String get pluginsCustomColor => 'Custom';

  @override
  String pluginsColorLabel(String label) {
    return 'Color: $label';
  }

  @override
  String get pluginsCoral => 'Coral';

  @override
  String get pluginsRouge => 'Rouge';

  @override
  String get pluginsOchre => 'Ochre';

  @override
  String get pluginsMoss => 'Moss';

  @override
  String get pluginsLake => 'Lake';

  @override
  String get pluginsIndigo => 'Indigo';

  @override
  String get pluginsHue => 'Hue';

  @override
  String get pluginsWallpaper => 'Wallpaper';

  @override
  String get pluginsFollowWallpaper => 'Use wallpaper colors';

  @override
  String get pluginsAllowHighPower => 'Allow high background power usage';

  @override
  String pluginsVivoBatteryPath(String app) {
    return 'Battery › Background power consumption management › $app';
  }

  @override
  String get pluginsXiaomiBatterySetting => 'Battery saver: No restrictions';

  @override
  String pluginsXiaomiBatteryPath(String app) {
    return 'Manage apps › $app › Battery saver';
  }

  @override
  String get pluginsHuaweiBatterySetting => 'Allow background activity';

  @override
  String pluginsHuaweiBatteryPath(String app) {
    return 'Battery › App launch › $app';
  }

  @override
  String get pluginsOppoBatterySetting => 'Allow background activity';

  @override
  String pluginsOppoBatteryPath(String app) {
    return 'Battery › App battery management › $app';
  }

  @override
  String get pluginsSamsungBatterySetting => 'Battery: Unrestricted';

  @override
  String pluginsSamsungBatteryPath(String app) {
    return 'Apps › $app › Battery';
  }

  @override
  String get pluginsVivoBatteryStep => 'Turn on “Allow high background power usage”';

  @override
  String pluginsXiaomiBatteryFullPath(String app) {
    return 'App settings › Manage apps › $app › Battery saver › No restrictions';
  }

  @override
  String get pluginsXiaomiAutostart => 'Turn on “Autostart” on the same page';

  @override
  String get pluginsHuaweiBatteryStep => 'Turn off “Manage automatically” and turn on “Allow background activity”';

  @override
  String get pluginsOppoBatteryStep => 'Turn on “Allow background activity”';

  @override
  String get pluginsSamsungBatteryStep => 'Select “Unrestricted”';

  @override
  String get pluginsBackgroundTitle => 'Background running';

  @override
  String get pluginsBackgroundDescription => 'Let chats finish in the background';

  @override
  String get pluginsSystem => 'System';

  @override
  String get pluginsSystemBatteryOptimization => 'System battery optimization';

  @override
  String get pluginsTurnedOff => 'Off';

  @override
  String get pluginsNotTurnedOff => 'On';

  @override
  String get pluginsStayOnline => 'Stay online';

  @override
  String get pluginsKeepEngineNotification =>
      'Keep background notifications on. They show the engine when idle and task status while busy.';

  @override
  String pluginsLockInRecents(String app) {
    return 'Lock $app in recent apps';
  }

  @override
  String get pluginsPhoneBrands => 'Phone brands';

  @override
  String get pluginsOtherBrands => 'Other brands';

  @override
  String pluginsConnectedHost(String host) {
    return 'Connected ($host)';
  }

  @override
  String pluginsConnectionError(String error) {
    return 'Couldn’t connect: $error';
  }

  @override
  String get pluginsConnecting => 'Connecting';

  @override
  String get pluginsDiagnosticsCopied => 'Diagnostics copied';

  @override
  String get pluginsDiagnostics => 'Diagnostics';

  @override
  String get pluginsDiagnosticsDescription => 'Include with bug reports. No API keys or tokens.';

  @override
  String get pluginsRuntime => 'Runtime';

  @override
  String get pluginsArchitecture => 'Architecture';

  @override
  String get pluginsBundledVersion => 'Bundled version';

  @override
  String get pluginsInstalledVersion => 'Installed version';

  @override
  String get pluginsErrorLabel => 'Error';

  @override
  String get pluginsConnection => 'Connection';

  @override
  String get pluginsAddress => 'Address';

  @override
  String get pluginsClient => 'Client';

  @override
  String get pluginsConfigured => 'Set';

  @override
  String get pluginsExport => 'Export';

  @override
  String get pluginsCopyDiagnostics => 'Copy diagnostics';

  @override
  String get pluginsDiagnosticsContents => 'Versions and connection status only';

  @override
  String get pluginsNotificationsPartlyBlocked => 'Some blocked by system';

  @override
  String get pluginsNotificationsBlocked => 'Blocked by system';

  @override
  String get pluginsTurnedOn => 'On';

  @override
  String get pluginsNotifications => 'Notifications';

  @override
  String get pluginsNotificationSettingsFailed =>
      'Couldn’t open system settings. Enable notifications in Settings › Apps › DSH Pocket › Notifications.';

  @override
  String get pluginsSystemNotificationsOff => 'System notifications are off';

  @override
  String get pluginsBackgroundNoAlerts => 'No alerts while in the background';

  @override
  String get pluginsApprovalNotificationsOff => '“Needs approval” notifications are off';

  @override
  String get pluginsBackgroundNoApprovalAlerts => 'No approval alerts while in the background';

  @override
  String get pluginsDoneNotificationsOff => '“Turn ended” notifications are off';

  @override
  String get pluginsBackgroundNoDoneAlerts => 'No completion or error alerts while in the background';

  @override
  String get pluginsFailedNotificationsOff => '“Turn failed” notifications are off';

  @override
  String get pluginsBackgroundNoFailedAlerts => 'No error alerts while in the background';

  @override
  String get pluginsSendTestNotification => 'Send test notification';

  @override
  String get pluginsSendTestNotificationSubtitle => 'Check sound, banners, and lock screen alerts';

  @override
  String get pluginsSendTestAction => 'Send';

  @override
  String get pluginsTestNotificationTitle => 'Test notification';

  @override
  String get pluginsTestNotificationBody => 'Notifications, sound, and banners are working';

  @override
  String get pluginsTestNotificationPublic => 'DSH notification test';

  @override
  String get pluginsTestNotificationSent => 'Test notification sent';

  @override
  String get pluginsTestNotificationBlocked => 'System notifications are off — couldn’t show the test notification';

  @override
  String get pluginsTurnOn => 'Turn on';

  @override
  String get pluginsNotificationsDescription => 'Get alerts when chats finish or need input';

  @override
  String get pluginsAllowNotifications => 'Allow notifications';

  @override
  String get pluginsNotificationsAndBanners => 'System notifications and top banners';

  @override
  String get pluginsAlerts => 'Alerts';

  @override
  String get pluginsRemoteAlertsRequirement => 'Remote host alerts need the app running and connected';

  @override
  String get pluginsTurnComplete => 'Turn complete';

  @override
  String get pluginsReplyPreview => 'Include the start of the reply';

  @override
  String get pluginsErrorOrStopped => 'Error or stopped';

  @override
  String get pluginsErrorOrStoppedDescription => 'Request failed, engine restarted, or stopped';

  @override
  String get pluginsApprovalDescription => 'Approval needed to run commands, edit files, and more';

  @override
  String get pluginsQuestions => 'Questions for you';

  @override
  String get pluginsQuestionsDescription => 'AI needs your answer';

  @override
  String get pluginsSystemSettings => 'System settings';

  @override
  String get pluginsLockScreenPrivacy => 'Chat content stays hidden on the lock screen';

  @override
  String get pluginsSoundBannerLockScreen => 'Sound, banners, and lock screen';

  @override
  String get pluginsEnableFloatingNotifications => 'Turn on “Floating notifications” if banners don’t appear';

  @override
  String get pluginsPersonalPreferences => 'Personal preferences';

  @override
  String get pluginsPreferencesDescription => 'New chats will follow these instructions';

  @override
  String get pluginsPreferencesHint => 'For example: Reply in Chinese. I mainly write Flutter.';

  @override
  String get pluginsSaving => 'Saving';

  @override
  String get pluginsShareLink => 'Share link';

  @override
  String get pluginsInstallPlugin => 'Install plugin';

  @override
  String get pluginsImportProfile => 'Import settings';

  @override
  String get pluginsImportTo => 'Import to';

  @override
  String get pluginsInstallTo => 'Install to';

  @override
  String get pluginsVerification => 'Verification';

  @override
  String get pluginsSize => 'Size';

  @override
  String get pluginsVerified => 'Verified';

  @override
  String get pluginsVerificationMismatch => 'Verification mismatch';

  @override
  String get pluginsCannotVerify => 'Can’t verify';

  @override
  String get pluginsVerifying => 'Verifying';

  @override
  String get pluginsPresets => 'Presets';

  @override
  String get pluginsSkills => 'Skills';

  @override
  String get pluginsAdded => 'Added';

  @override
  String get pluginsModified => 'Modified';

  @override
  String get pluginsNoChanges => 'No changes needed';

  @override
  String get pluginsUnavailable => 'Unavailable';

  @override
  String get pluginsHostProfileReadFailed => 'Couldn’t read this host’s settings';

  @override
  String get pluginsAlreadyMatches => 'This host already matches';

  @override
  String get pluginsUnsuccessful => 'Failed';

  @override
  String get pluginsSkipped => 'Skipped';

  @override
  String get pluginsView => 'Inspect';

  @override
  String get pluginsImport => 'Import';

  @override
  String get pluginsHostPluginsReadFailed => 'Couldn’t read this host’s plugins';

  @override
  String pluginsUpdateTo(String version) {
    return 'Update to $version';
  }

  @override
  String pluginsImportCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Import $count items',
      one: 'Import 1 item',
    );
    return '$_temp0';
  }

  @override
  String get pluginsImporting => 'Importing';

  @override
  String get pluginsInstallingActive => 'Installing';

  @override
  String pluginsImportFailedCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count items failed',
      one: '1 item failed',
    );
    return '$_temp0';
  }

  @override
  String get pluginsCouldNotInstall => 'Couldn’t install';

  @override
  String get pluginsEngineRestartToApply => 'Restart the engine to apply';

  @override
  String pluginsRemoteRestartToApply(String host) {
    return 'Restart DSH on $host to apply';
  }

  @override
  String pluginsImportedCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Imported $count items',
      one: 'Imported 1 item',
    );
    return '$_temp0';
  }

  @override
  String get pluginsLocalPluginUnshareable => 'Locally installed plugins can’t be shared';

  @override
  String get pluginsSharePlugin => 'Share plugin';

  @override
  String pluginsPluginCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count plugins', one: '1 plugin');
    return '$_temp0';
  }

  @override
  String pluginsSettingsCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count settings', one: '1 setting');
    return '$_temp0';
  }

  @override
  String pluginsPresetCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count presets', one: '1 preset');
    return '$_temp0';
  }

  @override
  String pluginsSkillCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count skills', one: '1 skill');
    return '$_temp0';
  }

  @override
  String get pluginsNothingSelected => 'Nothing selected';

  @override
  String get pluginsNext => 'Next';

  @override
  String get pluginsNothingToShare => 'Nothing to share';

  @override
  String get pluginsProfileReadFailed => 'Couldn’t read settings';

  @override
  String get pluginsShareProfile => 'Share configuration';

  @override
  String pluginsFileCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count files', one: '1 file');
    return '$_temp0';
  }

  @override
  String get pluginsShareNeedsUpdate => 'Update the app to open this';

  @override
  String get pluginsShareUnusable => 'This share code can’t be used';

  @override
  String get pluginsShareDamaged => 'This share code is incomplete or damaged';

  @override
  String get pluginsShareFileReadFailed => 'Couldn’t read this file';

  @override
  String get pluginsShareOpenFailed => 'Couldn’t open this share code';

  @override
  String get pluginsPluginShareTitle => 'DSH Go plugin';

  @override
  String get pluginsShareSheetOpenFailed => 'Couldn’t open sharing';

  @override
  String get pluginsSavePermissionDenied => 'Couldn’t save without storage permission';

  @override
  String get pluginsQrCode => 'QR code';

  @override
  String get pluginsSaveAsFile => 'Save as file';

  @override
  String get pluginsGistLinkReady => 'Gist link created';

  @override
  String get pluginsTooLargeShareFile => 'Too much content. Share as a file.';

  @override
  String get pluginsGenerateLink => 'Create link';

  @override
  String get pluginsGitHubToken => 'GitHub token';

  @override
  String get pluginsGistPermissionNeeded => 'Gist permission required';

  @override
  String get pluginsGenerateGistLink => 'Create Gist link';

  @override
  String get pluginsShareQrCode => 'Share code QR code';

  @override
  String pluginsUpdateCurrentWarning(String to) {
    return 'Uninstalls the current version before installing $to.\n\nIf it fails, the plugin will be removed and must be reinstalled.';
  }

  @override
  String pluginsUpdateVersionWarning(String from, String to) {
    return 'Uninstalls $from before installing $to.\n\nIf it fails, the plugin will be removed and must be reinstalled.';
  }

  @override
  String pluginsUninstalledRestartLocal(String title) {
    return 'Uninstalled “$title”. Restart the engine to finish removing it.';
  }

  @override
  String pluginsUninstalledRestartRemote(String title, String host) {
    return 'Uninstalled “$title”. Restart DSH on $host to finish removing it.';
  }

  @override
  String get pluginsEnableFailed => 'Couldn’t enable';

  @override
  String get pluginsDisableFailed => 'Couldn’t disable';

  @override
  String get pluginsEnabledRestartLocal => 'Enabled. Restart the engine to apply.';

  @override
  String pluginsEnabledRestartRemote(String host) {
    return 'Enabled. Restart DSH on $host to apply.';
  }

  @override
  String get pluginsDisabledRestartLocal => 'Disabled. Restart the engine to apply.';

  @override
  String pluginsDisabledRestartRemote(String host) {
    return 'Disabled. Restart DSH on $host to apply.';
  }

  @override
  String pluginsRelayCommandInstruction(String host) {
    return 'Over DSH Remote relay, plugins can only be toggled. Run this in a terminal on $host:';
  }

  @override
  String get pluginsPermissionLocalThirdParty =>
      'Runs with DSH’s permissions outside the workspace sandbox: can read/write files, run commands, and access API keys and granted phone storage.\nThird-party plugin — not reviewed by DSH.';

  @override
  String get pluginsPermissionLocalTrusted =>
      'Runs with DSH’s permissions outside the workspace sandbox: can read/write files, run commands, and access API keys and granted phone storage.\nOnly install plugins you trust.';

  @override
  String get pluginsPermissionRemoteThirdParty =>
      'Runs with DSH’s permissions outside the workspace sandbox: can read/write files, run commands, and access API keys.\nThird-party plugin — not reviewed by DSH.';

  @override
  String get pluginsPermissionRemoteTrusted =>
      'Runs with DSH’s permissions outside the workspace sandbox: can read/write files, run commands, and access API keys.\nOnly install plugins you trust.';

  @override
  String pluginsSelectedQrCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count items selected',
      one: '1 item selected',
    );
    return '$_temp0 · QR code available';
  }

  @override
  String pluginsSelectedFileCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count items selected',
      one: '1 item selected',
    );
    return '$_temp0 · Share as a file';
  }

  @override
  String get pluginsListSeparator => ', ';

  @override
  String pluginsActionFailure(String action, String reason) {
    return '$action: $reason';
  }

  @override
  String pluginsInventorySemantics(String title, String status) {
    return '$title, $status';
  }

  @override
  String pluginsSettingsChanges(String shown, int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count items', one: '1 item');
    return '$shown and more · $_temp0';
  }

  @override
  String get pluginsLoadStatus => 'Load status';

  @override
  String get pluginsLoadPartial => 'Partly active';

  @override
  String get pluginsLoadFailed => 'Load failed';

  @override
  String get pluginsLoadNotReady => 'Not ready';

  @override
  String get pluginsLoadMetadata => 'Metadata diagnostics';

  @override
  String pluginsLoadRunningCount(int running, int total) {
    return '$running of $total components running';
  }

  @override
  String get pluginsLoadUnreported => 'Not reported';

  @override
  String get pluginsLoadNoRuntimeDetail => 'The host did not return the runtime error details. Check its engine logs.';

  @override
  String get pluginsLoadRemoteLogs => 'Check the engine logs on this host.';

  @override
  String get pluginsWorkshopSection => 'Workshop items';

  @override
  String pluginsWorkshopCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count workshop items',
      one: '1 workshop item',
    );
    return '$_temp0';
  }

  @override
  String get pluginsWorkshopNotFound => 'Not found in Workshop';

  @override
  String get pluginsWorkshopUnavailable => 'Not available from Workshop';

  @override
  String get pluginsNeedHostForPlugins => 'Connect a host that can install plugins';

  @override
  String get pluginsWorkshopShareTitle => 'Share setup';

  @override
  String get pluginsWorkshopShareDefaultName => 'My setup';

  @override
  String get pluginsWorkshopShareNameHint => 'Setup name (optional)';

  @override
  String get pluginsWorkshopKindPet => 'Pixel pet';

  @override
  String get pluginsWorkshopKindCompanion => 'Companion';

  @override
  String get pluginsWorkshopKindTheme => 'Theme';

  @override
  String get pluginsWorkshopInstallFailed => 'Couldn’t install from Workshop';

  @override
  String get connectorsTitle => 'Connectors & MCP';

  @override
  String get connectorsEntrySubtitle => 'Connector accounts and the Host\'s MCP servers';

  @override
  String get connectorsHint =>
      'Official connectors such as Feishu and DingTalk, and the MCP servers the host runs. Open a connector to sign in to its account.';

  @override
  String get connectorsAccounts => 'Accounts';

  @override
  String get connectorsServers => 'MCP servers';

  @override
  String get connectorsEmpty => 'No connectors or MCP servers yet';

  @override
  String get connectorsEmptyHint =>
      'Switch on an official connector such as Feishu, DingTalk or Notion in plugins, or add an MCP server in the host’s config';

  @override
  String get connectorsFailed => 'That didn’t work. Try again';

  @override
  String get connectorsActions => 'More actions';

  @override
  String get connectorsProbe => 'Test connection';

  @override
  String get connectorsRestart => 'Restart';

  @override
  String get connectorsStateConnected => 'Connected';

  @override
  String get connectorsStateConnecting => 'Connecting';

  @override
  String get connectorsStateAuthorize => 'Needs authorization';

  @override
  String get connectorsStateFailed => 'Error';

  @override
  String get connectorsStateStopped => 'Stopped';

  @override
  String get connectorsRemoved => 'Removed from config; cleanup not finished';

  @override
  String connectorsProbeOk(int ms) {
    return 'Reached in $ms ms';
  }

  @override
  String get connectorsProbeFailed => 'Couldn’t reach it';

  @override
  String connectorsTools(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tools', one: '1 tool');
    return '$_temp0';
  }

  @override
  String get connectorsToolsTruncated => 'Too many tools; only some are listed';

  @override
  String connectorsStateTools(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Connected · $count tools',
      one: 'Connected · 1 tool',
    );
    return '$_temp0';
  }

  @override
  String get connectorsStateCredentials => 'Missing credentials';

  @override
  String get plugslotsSurfaceComposerTools => 'Plus panel tools';

  @override
  String get plugslotsSurfaceSessionActions => 'Chat actions';

  @override
  String get plugslotsSurfaceTurnNote => 'Turn notes';

  @override
  String get plugslotsSurfaceComposerActions => 'Composer buttons';

  @override
  String get plugslotsSurfaceMessageActions => 'Message menu';

  @override
  String get plugslotsSurfaceComposerStrip => 'Status line';

  @override
  String get plugslotsSurfacePanel => 'Panels';

  @override
  String get plugslotsNativeUi => 'Native UI';

  @override
  String plugslotsIssueCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count problems', one: '1 problem');
    return '$_temp0';
  }

  @override
  String get plugslotsAllGood => 'No problems';

  @override
  String plugslotsViewSize(String size) {
    return 'View $size';
  }

  @override
  String plugslotsInvokeMs(int ms) {
    return '$ms ms';
  }

  @override
  String get plugslotsLastView => 'Last view';

  @override
  String get plugslotsLastInvoke => 'Last response';

  @override
  String get plugslotsProblems => 'Problems';

  @override
  String get plugslotsNoProblems => 'No problems';

  @override
  String plugslotsWantsDraft(String plugin) {
    return '$plugin wants to read your draft';
  }

  @override
  String plugslotsWantsClipboard(String plugin) {
    return '$plugin wants to read your clipboard';
  }

  @override
  String plugslotsWantsBoth(String plugin) {
    return '$plugin wants to read your draft and clipboard';
  }

  @override
  String get plugslotsWantsWhen => 'Only when you tap it';

  @override
  String get plugslotsAllow => 'Allow';

  @override
  String plugslotsNoResponse(String plugin) {
    return '$plugin didn\'t respond';
  }

  @override
  String plugslotsFailed(String plugin) {
    return '$plugin ran into a problem';
  }

  @override
  String get plugslotsNeedsChat => 'Open a chat first';

  @override
  String plugslotsFromPlugin(String plugin) {
    return 'From $plugin';
  }

  @override
  String get plugslotsPanelOffline => 'Can\'t reach the plugin';

  @override
  String plugslotsIssueTooMany(int max) {
    return 'Up to $max; the rest are hidden';
  }

  @override
  String plugslotsIssueTrimmed(int max) {
    return 'Over $max characters; shortened';
  }

  @override
  String plugslotsIssueNeedsApp(String version) {
    return 'Needs DSH Go $version or later';
  }

  @override
  String get plugslotsIssueNewerProtocol => 'Needs a newer app';

  @override
  String get plugslotsIssueUnknownIcon => 'Unknown icon; using the default';

  @override
  String plugslotsIssueUnknownEffect(String name) {
    return 'Unsupported effect \"$name\"';
  }

  @override
  String get plugslotsIssueLate => 'Came back more than 3 s after the tap; ignored';

  @override
  String get plugslotsIssueHttps => 'Only https links';

  @override
  String plugslotsIssueUnknownPage(String page) {
    return 'No page called \"$page\"';
  }

  @override
  String get plugslotsIssueThrottled => 'Notices too frequent; skipped';

  @override
  String plugslotsIssueInvoke(String message) {
    return 'Call failed: $message';
  }

  @override
  String plugslotsIssueStream(String message) {
    return 'Data failed: $message';
  }

  @override
  String get plugslotsIssueMissing => 'Missing a required field';

  @override
  String get plugslotsIssueDuplicate => 'Duplicate id; skipped';

  @override
  String get plugslotsIssueNoPlacement => 'Nowhere to show it';

  @override
  String plugslotsWantsMessage(String plugin) {
    return '$plugin wants to read this reply';
  }

  @override
  String get plugslotsCodeInvalidManifest => 'The declaration is invalid; native parts are off';

  @override
  String get plugslotsCodeInvalidField => 'Wrong format; skipped';

  @override
  String get plugslotsCodeUnknownField => 'Unknown field; ignored';

  @override
  String get plugslotsCodeUnknownSurface => 'Not supported here yet; ignored';

  @override
  String get plugslotsCodeTooMany => 'Too many; the extras are hidden';

  @override
  String get plugslotsCodeTooLong => 'Too long; shortened';

  @override
  String get plugslotsCodeNoHandler => 'Not handled by the plugin yet; hidden';

  @override
  String get plugslotsCodeUndeclared => 'Registered but not declared; ignored';

  @override
  String get plugslotsCodeViewFile => 'Couldn\'t read the view file';

  @override
  String get plugslotsCodeBadEffect => 'Malformed action; skipped';

  @override
  String plugslotsCodeViolation(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count times', one: 'once');
    return 'Failed $_temp0';
  }

  @override
  String get plugslotsCodeDegraded => 'Too many errors; off until the next start';

  @override
  String get plugslotsCodeTimeout => 'The plugin didn\'t answer in time';

  @override
  String get plugslotsCodeRateLimited => 'Tapped too fast';

  @override
  String get plugslotsCodeNotFound => 'The plugin is off or missing';

  @override
  String get plugslotsCodePluginError => 'The plugin failed';

  @override
  String get plugslotsCodeInvalidView => 'The view is invalid';

  @override
  String get plugslotsCodeLimit => 'Too many subscriptions';

  @override
  String get plugslotsCodeOther => 'Other problem';

  @override
  String get plugslotsCodeUnknownEffect => 'Unsupported action; skipped';

  @override
  String get plugslotsNotDone => 'Didn\'t finish';

  @override
  String get plugslotsWorking => 'Working';

  @override
  String get plugslotsTapToCancel => 'Tap to cancel';

  @override
  String get plugslotsCodeTooManyPending => 'Two are still running';

  @override
  String get plugslotsCodeNoStream => 'The connection dropped';

  @override
  String plugslotsVoiceAsk(String plugin) {
    return 'Let $plugin hear you speak?';
  }

  @override
  String get plugslotsVoiceWhen =>
      'Reading stops the moment you speak. Your voice is checked on this phone, never saved or sent';

  @override
  String get plugslotsVoiceDeny => 'Don\'t allow';

  @override
  String get plugslotsVoiceSwitch => 'Hear you speak';

  @override
  String get plugslotsPickerUnavailable => 'File selection is unavailable on this device';

  @override
  String get plugslotsPickerBusy => 'Finish the current file selection first';

  @override
  String plugslotsPickerLimit(int count) {
    return 'Up to $count files, 8 MiB each and 16 MiB total';
  }

  @override
  String get plugslotsPickerFailed => 'Could not share the files with this plugin. Try again';

  @override
  String get plugslotsWebPlacesTitle => 'In DSH Web';

  @override
  String get plugslotsPlaceBesideComposer => 'Beside the composer';

  @override
  String get plugslotsPlaceHeader => 'Conversation header';

  @override
  String get plugslotsPlaceMessages => 'In messages';

  @override
  String get plugslotsPlaceOverlay => 'Floating layer';

  @override
  String get plugslotsPlaceSidebar => 'Sidebar';

  @override
  String get plugslotsPlaceRightbar => 'Right sidebar';

  @override
  String get plugslotsPlaceFiles => 'File previews';

  @override
  String get plugslotsPlaceSettings => 'Settings';

  @override
  String get plugslotsPlacePlugins => 'Plugins page';

  @override
  String get plugslotsPlaceNewChat => 'New conversation';

  @override
  String get plugslotsPlaceElsewhere => 'Elsewhere';

  @override
  String get plugslotsPlaceUnknown => 'Its web interface';

  @override
  String get plugslotsChatEntry => 'Plugins';

  @override
  String plugslotsChatWebFrom(String names) {
    return 'Web plugins · $names';
  }

  @override
  String get plugViewInvalid => 'Plugin view has an error';

  @override
  String get plugViewEmpty => 'No data yet';

  @override
  String get plugViewImageUnavailable => 'Can’t display image';

  @override
  String get plugViewUnavailableList => 'Can’t display list';

  @override
  String get plugViewUnavailableKeyValue => 'Can’t display details';

  @override
  String get plugViewUnavailableProgress => 'Can’t display progress';

  @override
  String get plugViewUnavailableTable => 'Can’t display table';

  @override
  String get plugViewUnavailableActions => 'Can’t display buttons';

  @override
  String plugViewFrom(String name) {
    return 'From $name';
  }

  @override
  String plugViewUnknownTone(String value) {
    return 'Unknown tone $value, ignored; available: good, warn, bad, info, muted';
  }

  @override
  String plugViewBadActionId(String value) {
    return 'Invalid action id $value; this element isn’t tappable';
  }

  @override
  String plugViewBadAction(String shape) {
    return 'An action must be an id string or $shape; ignored';
  }

  @override
  String plugViewArgsLimit(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit bytes', one: '1 byte');
    return 'Action args exceed $_temp0; ignored';
  }

  @override
  String plugViewUnknownIcon(String value) {
    return 'Unknown icon $value; drawn with the default icon';
  }

  @override
  String plugViewExpectedItems(String shape) {
    return 'Expected an array of $shape';
  }

  @override
  String plugViewSkippedItem(String shape) {
    return 'Expected $shape; item skipped';
  }

  @override
  String get plugViewBadMax => 'max must be a number above 0; using 100';

  @override
  String plugViewColumnLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first columns', one: '1 column');
    return '$_temp0, exceeding the limit of $second';
  }

  @override
  String plugViewFirstColumns(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit columns', one: '1 column');
    return 'Showing only the first $_temp0';
  }

  @override
  String plugViewFirstRows(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit rows', one: '1 row');
    return 'Showing only the first $_temp0';
  }

  @override
  String get plugViewOnePrimary => 'A view has at most one primary button; this one is drawn as plain';

  @override
  String get plugViewBadImageSource =>
      'Images take a plugin asset (asset:<path>, png, jpg, webp or gif) or a data:image/… URL';

  @override
  String get plugViewBadAspect => 'aspect must be a number from 0.25 to 4; ignored';

  @override
  String plugViewImageTooLarge(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit bytes', one: '1 byte');
    return 'data: image exceeds $_temp0';
  }

  @override
  String get plugViewImageDecode => 'Image can’t be decoded (PNG, JPEG, WebP or GIF only)';

  @override
  String get plugViewImagePixels => 'Image exceeds the size limit: 4096 per side, 4 million pixels in total';

  @override
  String plugViewTooDeep(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit levels', one: '1 level');
    return 'JSON nested deeper than $_temp0';
  }

  @override
  String get plugViewV2Content => 'Plugin content';

  @override
  String plugViewVersionFallback(String version) {
    return 'View version $version is not supported; using the compatible view';
  }

  @override
  String plugViewStyleInvalid(String values) {
    return 'Invalid style; expected $values';
  }

  @override
  String get plugViewStyleReserved => 'This appearance is reserved for the app; ignored';

  @override
  String get plugViewStyleContainerOnly => 'This style is only available on stack and row';

  @override
  String get plugViewStyleTextOnly => 'This style is only available on text, metric and callout';

  @override
  String plugViewContrastAdjusted(String mode, String before, String after, String minimum) {
    return '$mode: $before adjusted to $after, contrast at least $minimum:1';
  }

  @override
  String get plugViewRichLimit => 'Rich text exceeds the limit; truncated';

  @override
  String plugViewBadTrend(int max) {
    return 'trend takes 2–$max numbers (nulls allowed); ignored';
  }

  @override
  String plugViewGalleryPicture(int index) {
    return 'Picture $index';
  }

  @override
  String get pocketGitLogin => 'GitHub · Local Git and gh';

  @override
  String get pocketGitRestoring => 'Checking sign-in status…';

  @override
  String get pocketGitConnect =>
      'Local tools and agents will be able to read and write private repositories using this account.';

  @override
  String get pocketGitDetails =>
      'Local Git over HTTPS, gh, and agents can use this account to read and write public and private repositories (repo), read organization memberships (read:org), and edit Actions workflows (workflow). Authorize only if you trust local tasks.';

  @override
  String get pocketGitDisconnect =>
      'Signing out stops DSH Pocket from providing these credentials to local Git over HTTPS and gh. Other GitHub account bindings on this device are not changed.';

  @override
  String get pocketGitSyncing => 'Syncing access for local tools…';

  @override
  String get pocketGitConnected => 'Connected to local tools';

  @override
  String get pocketGitSyncFailed => 'Couldn’t connect local tools';

  @override
  String get pocketGitClearFailed => 'Local tools may still have access. Retry to clear it.';

  @override
  String get githubSignInTitle => 'Sign in with GitHub';

  @override
  String get githubSignInLead =>
      'Authorize this app to use your GitHub account. Review the permissions shown by GitHub before continuing.';

  @override
  String get githubSignInPreparing => 'Getting a code from GitHub…';

  @override
  String get githubSignInSteps => 'Enter this code on GitHub\'s verification page and authorize, then come back here.';

  @override
  String get githubSignInOpen => 'Copy and open GitHub';

  @override
  String get githubSignInCopied => 'Code copied';

  @override
  String get githubSignInWaiting => 'Waiting for you to authorize on GitHub…';

  @override
  String get githubSignInExpired => 'The code expired.';

  @override
  String get githubSignInDenied => 'You cancelled the authorization on GitHub.';

  @override
  String get githubSignInNetwork => 'Can\'t reach GitHub. Check the connection and try again.';

  @override
  String get githubSignInRejected =>
      'GitHub rejected this app\'s authorization request. Check the app authorization or try again later.';

  @override
  String get githubSignInUnconfigured => 'This build hasn\'t configured GitHub sign-in yet.';

  @override
  String get githubSignInAgain => 'Get a new code';

  @override
  String githubAccountLine(String login) {
    return 'GitHub account $login';
  }

  @override
  String get githubAccountSignOut => 'Sign out';

  @override
  String get githubAccountSignedOut =>
      'Signed out on this device. To fully revoke access, remove it under Applications in GitHub settings.';

  @override
  String get githubAccountSignOutFailed => 'Couldn\'t sign out. Try again later.';

  @override
  String get pullRequestRowTitle => 'PR';

  @override
  String get pullRequestDraft => 'Draft';

  @override
  String get pullRequestMerged => 'Merged';

  @override
  String get pullRequestClosed => 'Closed';

  @override
  String get pullRequestOpen => 'Open';

  @override
  String pullRequestChecksShort(int passed, int total) {
    return 'CI $passed/$total';
  }

  @override
  String get pullRequestConflicts => 'Conflicts';

  @override
  String get pullRequestChangesRequested => 'Changes requested';

  @override
  String get pullRequestApproved => 'Approved';

  @override
  String get pullRequestReviewRequired => 'Review required';

  @override
  String get pullRequestSignInValue => 'Sign in to see';

  @override
  String get pullRequestNoAccessValue => 'No access';

  @override
  String get pullRequestRateLimitedValue => 'GitHub rate limit';

  @override
  String get pullRequestCiFailing => 'Some checks failed';

  @override
  String get pullRequestCiRunning => 'Checks running';

  @override
  String get pullRequestCiPassing => 'All checks passed';

  @override
  String get pullRequestCiCancelled => 'A check was cancelled';

  @override
  String get pullRequestChecks => 'Checks';

  @override
  String pullRequestChecksFailed(int count) {
    return '$count failed';
  }

  @override
  String pullRequestChecksRunning(int count) {
    return '$count running';
  }

  @override
  String pullRequestChecksPassed(int count) {
    return '$count passed';
  }

  @override
  String pullRequestChecksCancelled(int count) {
    return '$count cancelled';
  }

  @override
  String pullRequestChecksSkipped(int count) {
    return '$count skipped';
  }

  @override
  String get pullRequestChecksNone => 'No checks on this commit';

  @override
  String get pullRequestChecksTruncated => 'Only the first 100 are listed';

  @override
  String pullRequestChecksShowRest(int count) {
    return '$count more';
  }

  @override
  String get pullRequestChecksHideRest => 'Show less';

  @override
  String get pullRequestReview => 'Review';

  @override
  String get pullRequestReviewNone => 'No reviews yet';

  @override
  String get pullRequestReviewWaiting => 'Waiting for review';

  @override
  String get pullRequestMerge => 'Merge';

  @override
  String get pullRequestMergeReady => 'Ready to merge';

  @override
  String get pullRequestMergeConflicts => 'Has conflicts to resolve';

  @override
  String get pullRequestMergeBlocked => 'Blocked by branch protection';

  @override
  String pullRequestMergeBehind(String base) {
    return 'Behind $base';
  }

  @override
  String get pullRequestMergeUnknown => 'GitHub is still checking';

  @override
  String get pullRequestOpenOnGitHub => 'Open on GitHub';

  @override
  String get pullRequestOpenFailed => 'Couldn\'t open the browser';

  @override
  String get pullRequestRefresh => 'Refresh';

  @override
  String get pullRequestStale => 'Can\'t reach GitHub right now. This is what it said last.';

  @override
  String pullRequestRateLimited(String time) {
    return 'Without a sign-in, GitHub allows 60 requests an hour per network; more at $time. Signed in, it’s 5000 an hour.';
  }

  @override
  String pullRequestSignInNeeded(String repo) {
    return '$repo may be private. Sign in to GitHub to see its pull request and checks.';
  }

  @override
  String pullRequestNoAccess(String login, String repo) {
    return 'The GitHub account @$login can\'t see $repo. An organization may need to approve this app on GitHub first, or use an account with access.';
  }

  @override
  String get pullRequestSignIn => 'Sign in to GitHub';

  @override
  String get pullRequestSwitchAccount => 'Use another account';

  @override
  String pullRequestSignedIn(String login) {
    return 'Checked as @$login on GitHub';
  }

  @override
  String get pullRequestAnonymous =>
      'Not signed in to GitHub: public repositories only, and GitHub allows 60 requests an hour per network';

  @override
  String get pullRequestSignOut => 'Sign out';

  @override
  String get pullRequestSignInTitle => 'Sign in to GitHub for PRs';

  @override
  String get pullRequestSignInLead =>
      'Signed in, private repositories\' pull requests and CI show too. GitHub\'s repo scope also allows writing; the app only uses it to read pull requests, checks and reviews. The token stays on this device and only goes to api.github.com. Revoke it any time in GitHub\'s Settings › Applications.';

  @override
  String get readListUpdating => 'Updating · previous results';

  @override
  String get readListOffline => 'Offline · previous results';

  @override
  String get readListFailed => 'Not updated · previous results';

  @override
  String get remoteDshMode => 'Instance management';

  @override
  String get remoteManaged => 'Managed';

  @override
  String get remoteAttachOnly => 'Attach only';

  @override
  String get remoteManagedHelp =>
      'Starts or reuses app-managed DSH. Never auto-replaces a live instance that can’t be reused.';

  @override
  String get remoteAttachOnlyHelp =>
      'Forwards to a fixed port on remote 127.0.0.1 only—never starts, stops, or restarts DSH.';

  @override
  String get remoteDshPort => 'Remote DSH port';

  @override
  String get remoteDshToken => 'DSH launch token';

  @override
  String get remoteDshTokenHelp =>
      'Paste the token from the existing instance’s launch URL. Stored securely on this phone only.';

  @override
  String get remoteAttachWorkingDirectoryHelp =>
      'Existing instances aren’t probed for a home folder. Enter a remote absolute path, or leave blank for DSH’s default.';

  @override
  String get remoteSshCompression => 'SSH compression';

  @override
  String get remoteSshCompressionHelp =>
      'On by default. Enables compression after auth, falling back to uncompressed if unsupported.';

  @override
  String get remoteRestartManaged => 'Restart managed DSH';

  @override
  String get remoteRestartManagedWarning =>
      'Stops and restarts the remote DSH tracked by the app, which may interrupt other clients and active chats.\n\nMake sure no one else is using it first. Regular connection tests never do this.';

  @override
  String get remoteErrSharedInstance =>
      'Managed DSH is running on the host, but its start command differs or its launch log is missing.\n\nIt wasn’t auto-restarted to protect shared use. Check settings, switch to “Attach only”, or choose “Restart managed DSH” in Edit host.';

  @override
  String get remoteErrAttachSettings => 'Enter a valid remote DSH port and launch token';

  @override
  String get remoteDshAttached => 'Connected to existing DSH';

  @override
  String get remoteConnectionSettings => 'Connection settings';

  @override
  String get remoteAutoConnectOnStartup => 'Connect to the last host';

  @override
  String get remoteAutoConnectOnStartupHint => 'When off, start on this phone';

  @override
  String get remoteStepConnect => 'Connect to server';

  @override
  String get remoteStepVerifyHostKey => 'Verify host fingerprint';

  @override
  String get remoteStepStartDsh => 'Start DSH';

  @override
  String get remoteStepTunnel => 'Create tunnel';

  @override
  String get remoteConnecting => 'Connecting';

  @override
  String get remoteConnected => 'Connected';

  @override
  String get remoteReconnecting => 'Reconnecting';

  @override
  String remoteReconnectAttempt(int count) {
    return 'Reconnecting · Attempt $count';
  }

  @override
  String get remoteErrInvalidServer => 'Invalid server address';

  @override
  String get remoteErrEmailPassword => 'Incorrect email or password';

  @override
  String get remoteErrHostNotInAccount => 'This host isn’t in your account';

  @override
  String get remoteHostFallback => 'This host';

  @override
  String get remoteErrHostOffline => 'Host is offline';

  @override
  String remoteErrHostRemoved(String name) {
    return '$name is no longer in your DSH Remote account';
  }

  @override
  String get remoteErrRelaySignInExpired => 'DSH Remote sign-in expired';

  @override
  String get remoteErrIdentityKeyChanged => 'Host identity key has changed';

  @override
  String get remoteErrIdentityUnconfirmed => 'Host identity fingerprint hasn’t been confirmed';

  @override
  String get remoteErrConnectionReplaced => 'Remote connection was replaced';

  @override
  String get remoteErrHostRejected => 'Host declined the connection';

  @override
  String get remoteErrHostNotOwned => 'Host isn’t in your DSH Remote account';

  @override
  String get remoteErrUpdateNeeded => 'Version mismatch. Update DSH Pocket and the host’s remote plugin';

  @override
  String get remoteErrVersionIncompatible => 'Update DSH or the remote plugin on the host';

  @override
  String get remoteErrSignInTimeout => 'Sign-in timed out';

  @override
  String get remoteSignInCancelled => 'Sign-in cancelled';

  @override
  String get remoteErrBrowserSignInUnsupported => 'Server doesn’t support browser sign-in';

  @override
  String get remoteErrTooManyRequests => 'Too many requests';

  @override
  String get remoteErrHostUnreachable => 'Can’t reach the remote host';

  @override
  String get remoteErrRemoteConnection => 'Couldn’t connect remotely';

  @override
  String get remoteOnline => 'Online';

  @override
  String get remoteOffline => 'Offline';

  @override
  String get remoteUnavailable => 'Unavailable';

  @override
  String get remoteErrHostNotFound => 'Host not found';

  @override
  String get remoteConnectionStopped => 'Remote connection stopped';

  @override
  String remoteBootstrapReusePort(int port) {
    return 'Using running DSH (port $port)';
  }

  @override
  String get remoteBootstrapStarting => 'Starting remote DSH…';

  @override
  String remoteErrCommandNotFound(String command) {
    return '“$command” not found on the host';
  }

  @override
  String get remoteErrDshMissing =>
      'dsh isn’t installed on this host. Install it first, or enter its full path as the start command.';

  @override
  String get remoteStartCommandExample => 'Example start command: ~/.nvm/versions/node/v22.0.0/bin/dsh web';

  @override
  String get remoteErrDshStartTimeout => 'Remote DSH took too long to start';

  @override
  String get remoteErrDshExited => 'Remote DSH exited right after starting';

  @override
  String get remoteErrDshStart => 'Couldn’t start remote DSH';

  @override
  String remoteExitCode(int code) {
    return 'Exit code $code';
  }

  @override
  String get remoteErrNoShell => 'Host has no usable sh. A Windows host needs Git for Windows.';

  @override
  String get remoteErrFingerprintChanged => 'Host fingerprint changed. Disconnected.';

  @override
  String get remoteErrFingerprintUnconfirmed => 'Host fingerprint hasn’t been confirmed';

  @override
  String get remoteHostTrustCancelled => 'Host trust cancelled';

  @override
  String get remoteCheckingDsh => 'Checking remote DSH…';

  @override
  String get remoteErrDshPort => 'Can’t reach the remote DSH port';

  @override
  String get remoteDshReused => 'Using DSH already running on the host';

  @override
  String get remoteDshStarted => 'Started DSH on the host';

  @override
  String get remoteErrDshTokenRejected =>
      'Remote DSH rejected the token and wasn’t auto-restarted. Check the token, or manually restart the managed instance in Edit host.';

  @override
  String get remoteErrDshSignIn => 'Couldn’t sign in to remote DSH';

  @override
  String get remoteErrDshTunnel => 'Couldn’t connect to DSH through the tunnel';

  @override
  String get remoteErrDshSignInExpired => 'Remote DSH sign-in expired';

  @override
  String get remoteErrDshStopped => 'Remote DSH stopped running';

  @override
  String get remoteErrSshDisconnected => 'SSH disconnected';

  @override
  String get remoteErrSshUnresponsive => 'SSH isn’t responding';

  @override
  String remoteRetryCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Retried $count times',
      one: 'Retried once',
    );
    return '$_temp0';
  }

  @override
  String get remoteErrSshNetworkChanged => 'SSH disconnected after a network change';

  @override
  String get remoteErrReadFingerprint => 'Couldn’t read the host fingerprint';

  @override
  String get remoteErrNoFingerprint => 'Server didn’t provide a host fingerprint';

  @override
  String get remoteErrPasswordMissing => 'Enter a password';

  @override
  String remoteErrAddressUnresponsive(String host, int port) {
    return '$host:$port isn’t responding';
  }

  @override
  String get remoteErrPrivateKeyMissing => 'Enter a private key';

  @override
  String get remoteErrKeyNeedsPassword => 'This private key needs a passphrase';

  @override
  String get remoteErrKeyPassword => 'Incorrect private key passphrase';

  @override
  String get remoteErrKeyUnreadable => 'Couldn’t read the private key';

  @override
  String remotePrivateKeyFormats(String error) {
    return 'Supports Ed25519, RSA and ECDSA private keys in OpenSSH and PEM formats.\n$error';
  }

  @override
  String remoteErrAddressRejected(String address) {
    return '$address refused the connection';
  }

  @override
  String remoteErrSshHostNotFound(String host) {
    return 'Host $host not found';
  }

  @override
  String remoteErrSshAddressUnresponsive(String address) {
    return '$address isn’t responding';
  }

  @override
  String get remoteErrUsernamePassword => 'Incorrect username or password';

  @override
  String get remoteErrPrivateKeyRejected => 'Server doesn’t accept this private key';

  @override
  String remoteAuthorizedKeysHelp(String username, String error) {
    return 'Check that the public key is in $username’s ~/.ssh/authorized_keys.\n$error';
  }

  @override
  String get remoteErrFingerprintUntrusted => 'Host fingerprint isn’t trusted';

  @override
  String get remoteErrSshHandshakeTimeout => 'SSH handshake timed out';

  @override
  String get remoteErrSshInterrupted => 'SSH connection interrupted';

  @override
  String get remoteErrSshConnection => 'Couldn’t connect over SSH';

  @override
  String get remoteErrCommandTimeout => 'Remote command timed out';

  @override
  String get remoteHostedErrNetwork => 'Can’t reach the sharing service. Check your connection and try again.';

  @override
  String get remoteHostedErrTooLarge => 'Chat is too large to create a link';

  @override
  String get remoteHostedErrRateLimited => 'Sharing too often. Try again later.';

  @override
  String get remoteHostedErrCreate => 'Couldn’t create link';

  @override
  String get remoteHostedErrUnavailable => 'Sharing service is unavailable. Try again later.';

  @override
  String get remoteHostedErrGone => 'Link expired or was deleted';

  @override
  String get remoteHostedErrForbidden => 'You don’t have permission to delete this link';

  @override
  String get remoteHostedErrBroken => 'Link is incomplete or damaged';

  @override
  String get remoteChat => 'Chat';

  @override
  String get remoteHostedTtlWeek => '7 days';

  @override
  String get remoteHostedTtlMonth => '30 days';

  @override
  String get remoteHostedTtlForever => 'Forever';

  @override
  String get remoteForumSignIn => 'Sign in to Forum';

  @override
  String get remoteForumSignInBenefits => 'Post, reply and like';

  @override
  String get remoteForumFinishSignIn => 'Finish signing in in your browser';

  @override
  String get remoteReopenBrowser => 'Reopen browser';

  @override
  String get remoteForumSettings => 'Forum settings';

  @override
  String get remoteForumAccount => 'Forum account';

  @override
  String get remoteForumTopic => 'Topic';

  @override
  String get remoteForumLikesReceived => 'Likes received';

  @override
  String get remoteForumDaysVisited => 'Days visited';

  @override
  String get remoteForumNotifications => 'Notifications';

  @override
  String remoteForumUnreadCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count unread', one: '1 unread');
    return '$_temp0';
  }

  @override
  String get remoteForumErrAddress => 'Invalid address';

  @override
  String get remoteForumAddress => 'Forum address';

  @override
  String remoteForumDefaultAddress(String host) {
    return 'Default: $host';
  }

  @override
  String get remoteRestoreDefault => 'Restore default';

  @override
  String get remoteForumUploadingImage => 'Uploading image…';

  @override
  String get remoteForumErrUploadImage => 'Couldn’t upload image';

  @override
  String get remoteForumTitleRequired => 'Add a title first';

  @override
  String get remoteForumCategoryRequired => 'Choose a category';

  @override
  String get remoteForumBodyRequired => 'Write something before sending';

  @override
  String remoteForumReplyCaption(String username, String title) {
    return 'Reply to @$username · $title';
  }

  @override
  String get remoteForumNewTopic => 'New topic';

  @override
  String get remoteForumTitle => 'Title';

  @override
  String get remoteForumComposerHint => 'Write something. Markdown supported.';

  @override
  String get remoteForumPublish => 'Publish';

  @override
  String get remoteForumImage => 'Image';

  @override
  String get remoteForumAttachShareCode => 'Attach share code';

  @override
  String get remoteForumPendingApproval => 'Submitted. Visible after approval.';

  @override
  String get remoteForumLatest => 'Latest';

  @override
  String get remoteForumTop => 'Top';

  @override
  String get remoteForumErrOpen => 'Couldn’t open Forum';

  @override
  String get remoteForumNoTopics => 'No topics yet';

  @override
  String get remoteForumPost => 'Post';

  @override
  String get remoteForum => 'Forum';

  @override
  String remoteForumNotificationsUnread(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Notifications, $count unread',
      one: 'Notifications, 1 unread',
    );
    return '$_temp0';
  }

  @override
  String get remoteForumSearch => 'Search';

  @override
  String get remoteForumSearchHint => 'Search topics and posts';

  @override
  String get remoteForumSignedIn => 'Signed in to Forum';

  @override
  String get remoteForumSignInForNotifications => 'Sign in to see notifications';

  @override
  String get remoteForumErrNotifications => 'Couldn’t load notifications';

  @override
  String get remoteForumNoNotifications => 'No notifications yet';

  @override
  String get remoteForumMarkAllRead => 'Mark all read';

  @override
  String get remoteForumSomeone => 'Someone';

  @override
  String remoteForumNotificationMention(String who) {
    return '$who mentioned you';
  }

  @override
  String remoteForumNotificationGroupMention(String who) {
    return '$who mentioned your group';
  }

  @override
  String remoteForumNotificationReply(String who) {
    return '$who replied to you';
  }

  @override
  String remoteForumNotificationQuote(String who) {
    return '$who quoted you';
  }

  @override
  String remoteForumNotificationEdit(String who) {
    return '$who edited your post';
  }

  @override
  String remoteForumNotificationLikes(String who, int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$who and others ($count people) liked your post',
      one: '$who liked your post',
    );
    return '$_temp0';
  }

  @override
  String remoteForumNotificationLike(String who) {
    return '$who liked your post';
  }

  @override
  String remoteForumNotificationLikedPosts(String who, int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$who liked $count of your posts',
      one: '$who liked 1 of your posts',
    );
    return '$_temp0';
  }

  @override
  String remoteForumNotificationReaction(String who) {
    return '$who reacted to your post';
  }

  @override
  String remoteForumNotificationMessage(String who) {
    return '$who sent you a private message';
  }

  @override
  String remoteForumNotificationMessageInvite(String who) {
    return '$who invited you to a private message';
  }

  @override
  String remoteForumNotificationTopicInvite(String who) {
    return '$who invited you to a topic';
  }

  @override
  String remoteForumNotificationNewReply(String who) {
    return '$who posted a new reply';
  }

  @override
  String remoteForumNotificationNewTopic(String who) {
    return '$who posted a new topic';
  }

  @override
  String remoteForumNotificationLink(String who) {
    return '$who linked to your post';
  }

  @override
  String remoteForumNotificationBadge(String badge) {
    return 'Earned the “$badge” badge';
  }

  @override
  String remoteForumNotificationMoved(String who) {
    return '$who moved your post';
  }

  @override
  String get remoteForumBookmarkReminder => 'Bookmark reminder';

  @override
  String get remoteForumTopicReminder => 'Topic reminder';

  @override
  String get remoteForumPostApproved => 'Your post was approved';

  @override
  String get remoteForumAdminProblems => 'Forum has issues to resolve';

  @override
  String get remoteForumNewNotification => 'New notification';

  @override
  String get remoteForumUnread => 'Unread';

  @override
  String get remoteForumErrShareCode => 'Couldn’t open share code';

  @override
  String get remoteForumPoll => 'Poll';

  @override
  String get remoteForumVideo => 'Video';

  @override
  String get remoteForumEmbed => 'Embedded content';

  @override
  String get remoteForumVoteOnWeb => 'Vote on Web';

  @override
  String get remoteForumErrSearch => 'Couldn’t search';

  @override
  String remoteForumNoSearchResults(String term) {
    return 'No results for “$term”';
  }

  @override
  String get remoteForumBookmarkRemoved => 'Bookmark removed';

  @override
  String get remoteForumBookmarkAdded => 'Bookmarked';

  @override
  String get remoteLinkCopied => 'Link copied';

  @override
  String get remoteForumErrTopic => 'Couldn’t open this topic';

  @override
  String get remoteForumTopicClosed => 'Topic is closed';

  @override
  String get remoteForumReplyHint => 'Write a reply…';

  @override
  String get remoteForumSignInToReply => 'Sign in to reply';

  @override
  String remoteForumReplyTo(String username) {
    return 'Reply to @$username';
  }

  @override
  String get remoteForumPostDeleted => 'Post deleted';

  @override
  String get remoteForumPostHidden => 'Post hidden';

  @override
  String get remoteForumUnlike => 'Unlike';

  @override
  String get remoteForumLike => 'Like';

  @override
  String get remoteForumRemoveBookmark => 'Remove bookmark';

  @override
  String get remoteForumBookmark => 'Bookmark';

  @override
  String get remoteForumActionPinned => 'Pinned the topic';

  @override
  String get remoteForumActionUnpinned => 'Unpinned the topic';

  @override
  String get remoteForumActionClosed => 'Closed the topic';

  @override
  String get remoteForumActionReopened => 'Reopened the topic';

  @override
  String get remoteForumActionAutoClosed => 'Topic closed automatically';

  @override
  String get remoteForumActionAutoOpened => 'Topic opened automatically';

  @override
  String get remoteForumActionArchived => 'Archived the topic';

  @override
  String get remoteForumActionUnarchived => 'Unarchived the topic';

  @override
  String get remoteForumActionListed => 'Made the topic public';

  @override
  String get remoteForumActionUnlisted => 'Unlisted the topic';

  @override
  String get remoteForumActionSplit => 'Split the topic';

  @override
  String get remoteForumActionBanner => 'Made the topic a banner';

  @override
  String get remoteForumActionRemoveBanner => 'Removed the banner';

  @override
  String get remoteForumActionUpdated => 'Updated the topic';

  @override
  String get remoteLoading => 'Loading';

  @override
  String get remoteForumJustNow => 'Just now';

  @override
  String remoteForumMinutesAgo(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count min ago', one: '1 min ago');
    return '$_temp0';
  }

  @override
  String remoteForumHoursAgo(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count h ago', one: '1 h ago');
    return '$_temp0';
  }

  @override
  String remoteForumDaysAgo(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count days ago', one: '1 day ago');
    return '$_temp0';
  }

  @override
  String remoteForumReplyCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count replies', one: '1 reply');
    return '$_temp0';
  }

  @override
  String remoteForumNewReplyCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count new replies', one: '1 new reply');
    return '$_temp0';
  }

  @override
  String get remoteForumNew => 'New';

  @override
  String remoteForumErrorRetry(String error) {
    return '$error · Retry';
  }

  @override
  String get remoteForumNoMore => 'No more';

  @override
  String get remoteHostKeyTrustTitle => 'Trust this host?';

  @override
  String remoteHostKeyFirstConnection(String name, String address) {
    return 'First time connecting to “$name” ($address). Verify the fingerprint to confirm it’s your host.';
  }

  @override
  String get remoteHostKeyTrustConnect => 'Trust and connect';

  @override
  String get remoteHostKeyChangedTitle => 'Identity fingerprint changed';

  @override
  String remoteRelayKeyChangedBody(String name) {
    return 'The identity key for “$name” has changed.\n\nContinue only if you reinstalled its remote plugin—otherwise someone may be impersonating this host.';
  }

  @override
  String remoteRelayKeyFirstBody(String name) {
    return 'First connection to “$name”. Make sure the fingerprint matches the host’s remote plugin before continuing.';
  }

  @override
  String get remoteHostKeyChangeWarning => 'DSH will refuse to connect if the fingerprint changes.';

  @override
  String get remoteHostKeyTrustAgain => 'Trust again';

  @override
  String get remoteHostKeyReading => 'Reading host fingerprint…';

  @override
  String remoteHostSwitcherSemantics(String name, String status) {
    return 'Current host: $name, $status. Switch host';
  }

  @override
  String get remoteSwitchHost => 'Switch host';

  @override
  String get remoteThisPhoneDsh => 'DSH on this phone';

  @override
  String get remoteRemoteLabel => 'Remote';

  @override
  String remoteRemotePlatform(String platform) {
    return 'Remote · $platform';
  }

  @override
  String get remoteRelaySwitchWarning =>
      'DSH Remote connects to one host at a time. Switching disconnects the previous host.';

  @override
  String get remoteConnectComputer => 'Connect a computer or server';

  @override
  String get remoteManageHosts => 'Manage remote hosts';

  @override
  String get remoteConnectionMethods => 'Via SSH or DSH Remote';

  @override
  String get remoteRelayLoginRequired => 'Enter the server address, email and password';

  @override
  String get remoteErrSignIn => 'Couldn’t sign in';

  @override
  String get remoteSelfHostedServer => 'Self-hosted server';

  @override
  String get remoteSelfHostedSignInHelp =>
      'Enter your server URL to sign in with email and password, or switch to it first for other sign-in options.';

  @override
  String get remoteUseServer => 'Use this server';

  @override
  String get remoteServerAddress => 'Server address';

  @override
  String get remoteEmail => 'Email';

  @override
  String get remotePassword => 'Password';

  @override
  String get remoteRestoreServer => 'Restore default server dsh.r2049.cn';

  @override
  String get remoteConsole => 'Remote console';

  @override
  String get remoteHostsIntro => 'Keep using DSH from your computer or server on your phone';

  @override
  String get remoteSshHosts => 'SSH hosts';

  @override
  String get remoteSshRequirements => 'Host needs SSH enabled and DSH installed';

  @override
  String get remoteAddSshHost => 'Add SSH host';

  @override
  String get remoteSshDirect => 'No third-party server';

  @override
  String get remoteWebConsole => 'Web remote console';

  @override
  String get remoteWebConsoleProvider => 'dsh.r2049.cn · Third-party page';

  @override
  String remoteActiveHost(String name) {
    return 'Using “$name”';
  }

  @override
  String get remoteSwitchToPhone => 'Use this phone';

  @override
  String get remoteSignInAgain => 'Sign in again';

  @override
  String get remoteHostSettings => 'Host settings';

  @override
  String get remoteReconnect => 'Reconnect';

  @override
  String get remoteReconnectingEllipsis => 'Reconnecting…';

  @override
  String remoteReconnectReason(String reason) {
    return 'Reconnecting · $reason';
  }

  @override
  String get remoteConnectedEncrypted => 'Connected · End-to-end encrypted';

  @override
  String remoteConnectedVia(String path) {
    return 'Connected · $path · End-to-end encrypted';
  }

  @override
  String get remotePathDirect => 'Direct';

  @override
  String get remotePathTurn => 'TURN';

  @override
  String get remotePathRelay => 'Relay';

  @override
  String remoteConnectedSsh(String address) {
    return 'Connected · SSH $address';
  }

  @override
  String get remoteErrRefreshHosts => 'Couldn’t refresh host list';

  @override
  String get remoteSwitchWarning => 'Connects to one host at a time. Switching disconnects the previous host.';

  @override
  String remoteHostOfflineHint(String name) {
    return '“$name” is offline. Start DSH on that computer and try again.';
  }

  @override
  String get remoteRefreshHosts => 'Refresh hosts';

  @override
  String get remoteSignOut => 'Sign out';

  @override
  String get remoteErrHostsRetry => 'Couldn’t load hosts · Tap to retry';

  @override
  String get remoteNoHosts => 'No hosts yet';

  @override
  String get remoteRelaySetupHelp => 'Install the remote plugin in the host’s DSH and sign in';

  @override
  String get remoteRelaySignOutTitle => 'Sign out of DSH Remote?';

  @override
  String get remoteRelaySignOutBody =>
      'Removes this phone from your account. DSH and chats on your hosts stay intact, and you can sign in again anytime.';

  @override
  String get remoteRelaySignInTitle => 'Sign in to DSH Remote';

  @override
  String get remoteRelaySignInHelp => 'No network setup. End-to-end encrypted connection.';

  @override
  String get remoteBrowserSignIn => 'Sign in in browser';

  @override
  String remoteSignInWithProvider(String provider) {
    return 'Continue with $provider';
  }

  @override
  String get remoteComingSoon => 'Coming soon';

  @override
  String get remoteSelfHostedEmailSignIn => 'Self-hosted server · Email sign-in';

  @override
  String get remoteBrowserSignInPending => 'Finish signing in in your browser…';

  @override
  String get remoteCopySignInLink => 'Copy sign-in link';

  @override
  String get remoteSshAddressRequired => 'Enter a host address (IP or domain)';

  @override
  String get remoteSshUsernameRequired => 'Enter a username';

  @override
  String get remoteSshPasswordRequired => 'Enter an SSH password, or use a private key';

  @override
  String get remoteSshKeyRequired => 'Paste the full private key (starting with -----BEGIN)';

  @override
  String get remoteHostKeyResetTitle => 'Reset host fingerprint?';

  @override
  String get remoteHostKeyResetBody =>
      'Only reset if the host was reinstalled or replaced. You’ll verify its fingerprint again on next connect.';

  @override
  String get remoteReset => 'Reset';

  @override
  String remoteDeleteHostTitle(String name) {
    return 'Delete “$name”?';
  }

  @override
  String get remoteDeleteHostBody =>
      'Deletes this host’s settings, saved password, and private key from this phone. DSH and chats on the host stay intact.';

  @override
  String remoteErrReadKey(String error) {
    return 'Couldn’t read: $error';
  }

  @override
  String get remoteErrPublicKeyFile => 'This isn’t a private key. Choose the file without .pub (such as id_ed25519).';

  @override
  String get remotePrivateKeyImported => 'Private key imported. You can delete the original file.';

  @override
  String get remoteEditHost => 'Edit host';

  @override
  String get remoteSshHostIntro => 'Connect to DSH on your computer or server';

  @override
  String get remoteHostBasicInfo => 'Basic information';

  @override
  String get remoteHostNameHint => 'For example: computer, home Mac';

  @override
  String get remoteHost => 'Host';

  @override
  String get remoteHostAddressHint => '192.168.1.20 or example.com';

  @override
  String get remoteUsername => 'Username';

  @override
  String get remotePort => 'Port';

  @override
  String get remoteAuthentication => 'Sign-in method';

  @override
  String get remotePasswordStorageHelp => 'Saved only on this phone, encrypted by Android Keystore';

  @override
  String get remoteKeyStorageHelp =>
      'Saved only on this phone, encrypted by Android Keystore. Supports Ed25519, RSA and ECDSA.';

  @override
  String get remotePasswordStorageHelpIos => 'Saved only on this phone, encrypted by the system keychain';

  @override
  String get remoteKeyStorageHelpIos =>
      'Saved only on this phone, encrypted by the system keychain. Supports Ed25519, RSA and ECDSA.';

  @override
  String get remotePrivateKey => 'Private key';

  @override
  String get remoteShow => 'Show';

  @override
  String get remoteImportKeyFile => 'Import from file';

  @override
  String get remotePrivateKeyPassword => 'Private key passphrase (optional)';

  @override
  String get remoteStartCommand => 'Start command';

  @override
  String get remoteStartCommandHelp => 'If installed with nvm, you can enter the full path';

  @override
  String get remoteWorkingDirectory => 'Working directory (optional)';

  @override
  String get remoteWorkingDirectoryHelp => 'Default folder for new chats. Supports ~/.';

  @override
  String get remoteHostFingerprint => 'Host fingerprint';

  @override
  String get remoteHostKeyNotConfirmed => 'Not confirmed yet';

  @override
  String get remoteHostKeyFirstCheck => 'You’ll be asked to check the fingerprint on first connection';

  @override
  String get remoteDeleteHost => 'Delete this host';

  @override
  String get remoteTesting => 'Testing';

  @override
  String get remoteTestConnection => 'Test';

  @override
  String get remoteHostedUpdateRequired => 'Update DSH to open this link';

  @override
  String get remoteHostedCannotOpen => 'Can’t open this link';

  @override
  String get remoteOpening => 'Opening…';

  @override
  String get remoteHostedNeverExpires => 'Never expires';

  @override
  String get remoteHostedExpired => 'Expired';

  @override
  String get remoteHostedExpiresToday => 'Expires today';

  @override
  String get remoteHostedExpiresTomorrow => 'Expires tomorrow';

  @override
  String remoteHostedExpiresOn(String date) {
    return 'Expires $date';
  }

  @override
  String get remoteHostedDeleteTitle => 'Delete this link?';

  @override
  String remoteHostedDeleteBody(String title) {
    return 'The link for “$title” will stop working immediately';
  }

  @override
  String get remoteHostedLinkDeleted => 'Link deleted';

  @override
  String get remoteUndo => 'Undo';

  @override
  String get remoteHostedMyLinks => 'My shared links';

  @override
  String get remoteHostedNoLinks => 'No shared links yet';

  @override
  String get remoteHostedErrDeleteNetwork => 'Couldn’t delete. Check your connection and try again.';

  @override
  String get remoteHostedErrDelete => 'Couldn’t delete. Try again later.';

  @override
  String get remoteDirectoryPickerTitle => 'Choose folder';

  @override
  String get remoteDirectoryChoose => 'Choose';

  @override
  String get remoteDirectoryDefault => 'Default working directory';

  @override
  String get remoteDirectoryHome => 'Home';

  @override
  String get remoteDirectoryPhoneStorage => 'Phone storage';

  @override
  String get remoteDirectoryDownloads => 'Downloads';

  @override
  String get remoteDirectoryDownloadsPath => 'Phone storage/Download';

  @override
  String get remoteDirectoryDocuments => 'Documents';

  @override
  String get remoteDirectoryDocumentsPath => 'Phone storage/Documents';

  @override
  String get remoteDirectoryLocations => 'Locations';

  @override
  String get remoteDirectoryRecent => 'Recent';

  @override
  String get remoteDirectoryEnterPath => 'Enter path';

  @override
  String get remoteDirectoryGo => 'Go';

  @override
  String get remoteDirectoryAbsolutePath => 'Enter the full path, like /root/workspace or C:/Users/me';

  @override
  String get remoteDirectoryNewFolder => 'New folder';

  @override
  String remoteDirectoryParentCaption(String name) {
    return 'In “$name”';
  }

  @override
  String get remoteDirectoryFolderName => 'Folder name';

  @override
  String get remoteDirectoryRoot => 'Root';

  @override
  String get remoteDirectoryErrCreate => 'Couldn’t create folder';

  @override
  String get remoteDirectoryNoSubfolders => 'No subfolders here';

  @override
  String get remoteDirectoryHideHidden => 'Hide hidden folders';

  @override
  String remoteDirectoryShowHidden(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Show $count hidden folders',
      one: 'Show 1 hidden folder',
    );
    return '$_temp0';
  }

  @override
  String get remoteDirectoryTruncated => 'Too many folders. Only the first ones are listed.';

  @override
  String get remoteWorkspaceAdd => 'Add workspace';

  @override
  String remoteWorkspaceAdded(String name) {
    return 'Added “$name”';
  }

  @override
  String get remoteWorkspaceErrAdd => 'Couldn’t add workspace';

  @override
  String get remoteWorkspaceNoChats => 'No chats';

  @override
  String remoteWorkspaceChatCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count chats', one: '1 chat');
    return '$_temp0';
  }

  @override
  String get remoteWorkspaceErrRename => 'Couldn’t rename';

  @override
  String remoteWorkspaceRemoved(String name) {
    return 'Removed “$name”';
  }

  @override
  String get remoteWorkspaceErrRemove => 'Couldn’t remove workspace';

  @override
  String get remoteWorkspaceRename => 'Rename workspace';

  @override
  String get remoteWorkspaceName => 'Workspace name';

  @override
  String get remoteWorkspaceNameRequired => 'Give it a name';

  @override
  String remoteWorkspaceRemoveTitle(String name) {
    return 'Remove “$name”?';
  }

  @override
  String get remoteWorkspaceRemoveBody => 'Folder and chats stay';

  @override
  String get remoteWorkspaceRemove => 'Remove';

  @override
  String get remoteWorkspace => 'Workspace';

  @override
  String get remoteWorkspaceNewChatHere => 'New chat here';

  @override
  String get remoteWorkspaceUnpin => 'Unpin';

  @override
  String get remoteWorkspaceGroup => 'Group';

  @override
  String get remoteWorkspaceUngrouped => 'Ungrouped';

  @override
  String get remoteWorkspaceRemoveAction => 'Remove workspace';

  @override
  String get remoteWorkspaceNewGroup => 'New group';

  @override
  String get remoteWorkspaceGroupName => 'Group name';

  @override
  String remoteDirectoryPhonePath(String path) {
    return 'Phone storage/$path';
  }

  @override
  String get remoteDirectoryInvalidName => 'Name can’t contain “/”';

  @override
  String get remoteWorkspaceErrNameConflict => 'A workspace with this name already exists';

  @override
  String get remoteWorkspaceErrInvalidPath => 'This folder can’t be used as a workspace';

  @override
  String get remoteWorkspaceErrNotFound => 'This workspace no longer exists';

  @override
  String get remoteDirectoryErrUnreadable => 'Couldn’t open this folder';

  @override
  String get remoteDirectoryErrExists => 'A folder with this name already exists';

  @override
  String get remoteDirectoryErrUnavailable => 'This host can’t browse folders here';

  @override
  String get remoteWorkspaceErrUnsupported => 'This host doesn’t support this action';

  @override
  String get remoteWorkspaceAllChats => 'All chats';

  @override
  String remoteWorkspaceSwitcherSemantics(String name) {
    return 'Workspace: $name. Switch workspace';
  }

  @override
  String get remoteWorkspaceManage => 'Manage workspaces';

  @override
  String get remoteWorkspaceErrLoad => 'Couldn’t load workspaces';

  @override
  String get remoteWorkspaceEmpty => 'No workspaces yet';

  @override
  String get remoteWorkspaceEmptyHint => 'Add the folders you use most';

  @override
  String remoteWorkspaceCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count workspaces', one: '1 workspace');
    return '$_temp0';
  }

  @override
  String remoteDirectoryConfirmFolder(String action, String name) {
    return '$action “$name”';
  }

  @override
  String remoteHostKeyMismatchDetail(String saved, String received, String type) {
    return 'If the host was reinstalled or replaced, reset its fingerprint in host settings.\nSaved: $saved\nReceived: $received ($type)';
  }

  @override
  String remoteForumCompactReplies(int count, String label) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$label replies', one: '$label reply');
    return '$_temp0';
  }

  @override
  String remoteForumCompactViews(int count, String label) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$label views', one: '$label view');
    return '$_temp0';
  }

  @override
  String remoteForumYearDate(int year, String month, int day) {
    String _temp0 = intl.Intl.selectLogic(month, {
      '1': 'Jan',
      '2': 'Feb',
      '3': 'Mar',
      '4': 'Apr',
      '5': 'May',
      '6': 'Jun',
      '7': 'Jul',
      '8': 'Aug',
      '9': 'Sep',
      '10': 'Oct',
      '11': 'Nov',
      '12': 'Dec',
      'other': '$month',
    });
    return '$_temp0 $day, $year';
  }

  @override
  String remoteHostedMonthDate(String month, int day) {
    String _temp0 = intl.Intl.selectLogic(month, {
      '1': 'Jan',
      '2': 'Feb',
      '3': 'Mar',
      '4': 'Apr',
      '5': 'May',
      '6': 'Jun',
      '7': 'Jul',
      '8': 'Aug',
      '9': 'Sep',
      '10': 'Oct',
      '11': 'Nov',
      '12': 'Dec',
      'other': '$month',
    });
    return '$_temp0 $day';
  }

  @override
  String remoteHostedYearDate(int year, String month, int day) {
    String _temp0 = intl.Intl.selectLogic(month, {
      '1': 'Jan',
      '2': 'Feb',
      '3': 'Mar',
      '4': 'Apr',
      '5': 'May',
      '6': 'Jun',
      '7': 'Jul',
      '8': 'Aug',
      '9': 'Sep',
      '10': 'Oct',
      '11': 'Nov',
      '12': 'Dec',
      'other': '$month',
    });
    return '$_temp0 $day, $year';
  }

  @override
  String remoteForumTenThousands(String value) {
    return '$value × 10,000';
  }

  @override
  String get remoteForumSemanticsSeparator => ', ';

  @override
  String remoteHostKeyVerifyCommand(String command) {
    return 'Run $command on the host to verify this fingerprint. DSH will block connections if it ever changes.';
  }

  @override
  String remoteSshInstallCommand(String command) {
    return 'DSH not installed? Run $command on the host.';
  }

  @override
  String remoteRelayProvider(String project) {
    return 'Service by $project';
  }

  @override
  String remoteRelayProviderServer(String project, String server) {
    return 'Service by $project · Current server: $server';
  }

  @override
  String remoteQuotedHostName(String name) {
    return '“$name”';
  }

  @override
  String remoteErrorDetail(String message, String detail) {
    return '$message ($detail)';
  }

  @override
  String get remotePathLan => 'LAN';

  @override
  String get remotePathP2p => 'P2P';

  @override
  String get remoteNetworkDetails => 'Network details';

  @override
  String get remoteNetworkAutomatic =>
      'Automatically tries LAN → P2P → TURN → Relay, with end-to-end encryption throughout.';

  @override
  String get remoteNetworkCurrentPath => 'Current path';

  @override
  String get remoteNetworkConnectDuration => 'Connection time';

  @override
  String get remoteNetworkRoundTripTime => 'Round-trip time (RTT)';

  @override
  String get remoteNetworkUnmeasured => 'Not measured';

  @override
  String get remoteNetworkUnknownPath => 'Not confirmed';

  @override
  String remoteNetworkMilliseconds(int value) {
    return '$value ms';
  }

  @override
  String get remoteNetworkMeasure => 'Refresh network / measure latency';

  @override
  String get remoteNetworkMeasuring => 'Measuring…';

  @override
  String get remoteNetworkMeasureFailed => 'Couldn’t measure latency. Try again later.';

  @override
  String get remoteNetworkDisconnected => 'Disconnected. Reconnect to measure latency.';

  @override
  String get remoteNetworkFallback => 'Fallback reason';

  @override
  String get remoteNetworkFallbackUnknown => 'Direct connection failed; switched to an available route.';

  @override
  String get remoteNetworkFallbackWebrtcUnavailable => 'WebRTC is unavailable on this device; using Relay.';

  @override
  String get remoteNetworkFallbackDirectFailed => 'LAN / P2P failed; tried fallback route.';

  @override
  String get remoteNetworkFallbackDirectTimeout => 'LAN / P2P timed out; tried fallback route.';

  @override
  String get remoteNetworkFallbackDirectRecentlyFailed => 'Recent direct attempt failed; using relay for now.';

  @override
  String get remoteNetworkFallbackTurnUnavailable => 'TURN is unavailable; using Relay.';

  @override
  String get remoteNetworkFallbackTurnFailed => 'TURN couldn’t connect; using Relay.';

  @override
  String get remoteNetworkFallbackTurnTimeout => 'TURN timed out; using Relay.';

  @override
  String get remoteNetworkFallbackPathUnverified => 'The WebRTC route type hasn’t been confirmed.';

  @override
  String get remoteNetworkSnapshotHint => 'Shows the last measured route and latency. Refresh to retest.';

  @override
  String get remoteNetworkObservedAt => 'Last checked';

  @override
  String get remoteHostedLoadFailed => 'Couldn’t load saved links. Please retry.';

  @override
  String get remoteHostedSaveFailed => 'Couldn’t save link changes. Please retry.';

  @override
  String get remoteHostedDeleteSaveFailed => 'Deletion didn’t save—the link is still active. Please retry.';

  @override
  String get remoteHostedUndoUnsaved =>
      'Deletion cancelled for now, but the undo wasn’t saved and may resume after restart. Retry saving in “My shared links”.';

  @override
  String get remoteHostedUndoFailed => 'Couldn’t restore sharing—deletion may have started. Check “My shared links”.';

  @override
  String get remoteHostedCreatedUnsaved =>
      'Link created and ready to share, but not saved locally. Keep a copy and retry saving in “My shared links”.';

  @override
  String get remoteHostedStopFailed => 'Couldn’t stop sharing—the link is still active. Please retry.';

  @override
  String get remoteNetworkLocalIpVersion => 'Phone ICE IP version';

  @override
  String get remoteNetworkRemoteIpVersion => 'Host ICE IP version';

  @override
  String get remoteNetworkIceProtocol => 'ICE protocol';

  @override
  String get remoteCompactHistory => 'Compact history';

  @override
  String get remoteErrHistoryModeChanged =>
      'This host no longer supports compact history. Switch hosts and back, or restart the app to reload.';

  @override
  String get remoteCompactHistoryHint =>
      'Trims tool details in older messages while keeping live replies and approvals intact.\n\nApplies after switching hosts or restarting the app; older hosts still send full history.';

  @override
  String get searchKwRemoteCompactHistory => 'compact slim lite history tools transfer bandwidth remote';

  @override
  String get devicesTitle => 'Signed-in devices';

  @override
  String get devicesHint => 'Phones, computers and browsers signed in to this host. Sign out any you don’t recognize.';

  @override
  String get devicesEntryHint => 'See which devices are connected to this host';

  @override
  String get devicesLoadFailed => 'Couldn’t load the device list';

  @override
  String get devicesUnavailable => 'This host doesn’t provide a device list';

  @override
  String get devicesThisDevice => 'This device';

  @override
  String get devicesOnline => 'Online';

  @override
  String devicesLastSignIn(String when) {
    return 'Signed in $when';
  }

  @override
  String get devicesInsecure => 'Not encrypted';

  @override
  String get devicesKindPhone => 'Phone';

  @override
  String get devicesKindDesktop => 'Desktop app';

  @override
  String get devicesKindBrowser => 'Browser';

  @override
  String get devicesKindOther => 'Other device';

  @override
  String get devicesSignOut => 'Sign out';

  @override
  String devicesSignOutTitle(String name) {
    return 'Sign out “$name”?';
  }

  @override
  String get devicesSignOutBody => 'It will have to sign in again to connect to this host.';

  @override
  String devicesSignedOut(String name) {
    return '“$name” has been signed out';
  }

  @override
  String devicesSignOutUnconfirmed(String name) {
    return 'Couldn’t confirm “$name” is fully signed out. Some sign-ins may already be revoked; check again shortly.';
  }

  @override
  String get devicesSignOutNotFound => 'That device couldn’t be found. It may have signed out already.';

  @override
  String get devicesSignOutInProgress => 'Signing out. Check again in a moment.';

  @override
  String get devicesSignOutUnsupported => 'This device’s sign-in can’t be revoked remotely';

  @override
  String get devicesSignOutFailed => 'Couldn’t sign out. Try again.';

  @override
  String get dsImportTitle => 'Import DeepSeek chats';

  @override
  String dsImportHint(int max) {
    return 'Your DeepSeek chat history comes into this workspace, one session per chat, up to $max at a time.';
  }

  @override
  String get dsImportUnavailable => 'This host can’t import DeepSeek chats';

  @override
  String get dsImportFromAccount => 'From the host’s DeepSeek account';

  @override
  String get dsImportFromAccountHint =>
      'The host asks DeepSeek for an export, then downloads and imports it. This can take a few minutes.';

  @override
  String get dsImportFromArchive => 'Choose an export ZIP';

  @override
  String get dsImportFromArchiveHint => 'The file from “Export all chats” in DeepSeek’s settings';

  @override
  String get dsImportStarting => 'Starting…';

  @override
  String get dsImportExporting => 'DeepSeek is preparing the export…';

  @override
  String dsImportDownloading(String received, String total) {
    return 'Downloading the export $received / $total MB';
  }

  @override
  String dsImportProgress(int done, int total) {
    return 'Importing $done / $total';
  }

  @override
  String get dsImportKeepsWritten => 'If you cancel or the connection drops, chats already imported are kept';

  @override
  String dsImportDone(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count chats', one: '1 chat');
    return 'Imported $_temp0';
  }

  @override
  String dsImportSkipped(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count chats couldn’t be imported',
      one: '1 chat couldn’t be imported',
    );
    return '$_temp0';
  }

  @override
  String dsImportOmitted(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count more chats are over the limit and weren’t imported',
      one: '1 more chat is over the limit and wasn’t imported',
    );
    return '$_temp0';
  }

  @override
  String get dsImportOpen => 'Open the first one';

  @override
  String get dsImportCancelled => 'Cancelled. Chats already imported are kept.';

  @override
  String get dsImportInterrupted => 'The connection dropped. Chats already imported are kept; you can import again.';

  @override
  String get dsImportFailed => 'Import failed. Try again.';

  @override
  String get dsImportBusy => 'Another import is running on the host. Try again later.';

  @override
  String get dsImportSignedOut => 'The host isn’t signed in to DeepSeek, or the account has no chats';

  @override
  String get dsImportExportTimeout => 'DeepSeek took too long to export. Try again later.';

  @override
  String get dsImportExportFailed => 'Couldn’t get the export from DeepSeek. Try again later.';

  @override
  String get dsImportTooLarge => 'The file is larger than the host allows';

  @override
  String get dsImportNotExport => 'This isn’t a DeepSeek export ZIP, or it’s damaged';

  @override
  String get dsImportEmpty => 'The export has no chats';

  @override
  String get dsImportNoWorkspace => 'This workspace no longer exists';

  @override
  String get dsImportPhaseExport => 'Export';

  @override
  String get dsImportPhaseDownload => 'Download';

  @override
  String get dsImportPhaseWrite => 'Write';

  @override
  String get dsImportWriting => 'Writing sessions';

  @override
  String get devicesSignOutShort => 'Sign out';

  @override
  String get execHostTitle => 'Runs on';

  @override
  String get execHostLocal => 'This host';

  @override
  String get execHostLocalHint => 'Commands and files stay on the machine DSH runs on';

  @override
  String get execHostHint =>
      'Where this session’s commands and file reads and writes happen. Other computers connect over SSH: pick one, then a folder.';

  @override
  String get execHostPickFolder => 'Pick a folder';

  @override
  String get execHostFailed => 'That didn’t change. Try again';

  @override
  String get execHostListFailed => 'Couldn’t read this computer’s folders';

  @override
  String get execHostNoFolders => 'No folders in here';

  @override
  String get execHostTruncated => 'Too many folders; only some are listed';

  @override
  String execHostRunHere(String folder) {
    return 'Run in “$folder”';
  }

  @override
  String get execHostRunHereEmpty => 'Run here';

  @override
  String get execHostLocalPhone => 'This phone';

  @override
  String get execHostLocalPhoneHint => 'Commands and files stay on this phone';

  @override
  String get execHostEmptyTitle => 'No computers to run on yet';

  @override
  String get execHostEmptyRemote => 'Add a Host to ~/.ssh/config on the computer DSH runs on, and it shows up here.';

  @override
  String get execHostEmptyLocal =>
      'Computers you add under Remote show up here. Pick one and commands run there while the conversation stays on your phone.';

  @override
  String get execHostAdd => 'Add a computer';

  @override
  String execHostConnecting(String host) {
    return 'Connecting to $host…';
  }

  @override
  String get execHostPreparing =>
      'The first connection sets up a place to run on this computer. It can take half a minute';

  @override
  String get execHostHome => 'Home';

  @override
  String get execHostEnterPath => 'Enter a path';

  @override
  String get execHostPathHint => 'Full path';

  @override
  String execHostHiddenCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count more hidden folders',
      one: '1 more hidden folder',
    );
    return '$_temp0';
  }

  @override
  String get execHostShowHidden => 'Show';

  @override
  String get execHostErrNoFolder => 'That folder isn’t on this computer';

  @override
  String get execHostErrUnknownHost => 'This computer is no longer on the list';

  @override
  String get execHostErrRefused => 'This session can’t change where it runs right now';

  @override
  String get execHostErrHostKey => 'This computer’s host key doesn’t match the one on record, so it wasn’t connected';

  @override
  String get execHostErrAuth => 'Sign-in was refused. Check the user name and key';

  @override
  String get execHostErrNoHost => 'Couldn’t find this computer. Check the address';

  @override
  String get execHostErrConnRefused => 'This computer refused the connection. Make sure SSH is on';

  @override
  String get execHostErrNetwork => 'Couldn’t reach this computer. Check the network';

  @override
  String get execHostErrPrepare => 'Couldn’t set up a place to run on this computer';

  @override
  String get execHostErrUnavailable => 'Couldn’t reach this computer';

  @override
  String get remotePairEntry => 'Pair a computer by scanning';

  @override
  String get remotePairEntryHint =>
      'Scan the QR code in your computer’s Remote plugin. No Remote account needed (sign in to DeepSeek first).';

  @override
  String get remotePairAddComputer => 'Add a computer by scanning';

  @override
  String get remotePairTitle => 'Pair a computer';

  @override
  String get remotePairSubtitle => 'No Remote account needed; your DeepSeek password and tokens are never sent.';

  @override
  String get remotePairNeedsDeepSeek => 'Sign in to DeepSeek first';

  @override
  String get remotePairNeedsDeepSeekBody =>
      'Sign in to DeepSeek in DSH Pocket first.\n\nPairing only sends your account ID to label this phone—never your password, cookie, or token.';

  @override
  String get remotePairScanHint => 'Scan the pairing QR code in your computer’s Remote plugin';

  @override
  String get remotePairPasteLink => 'Paste pairing link';

  @override
  String get remotePairPasteEmpty => 'No pairing link on the clipboard';

  @override
  String get remotePairScannerFailed => 'QR scanner unavailable. Paste the pairing link instead.';

  @override
  String get remotePairFromImage => 'From photos';

  @override
  String get remotePairImageNoCode => 'No QR code found in that image';

  @override
  String get remotePairCameraDenied =>
      'Camera access denied. Enable it in Settings, or use “From photos” or “Paste pairing link”.';

  @override
  String get remotePairCameraFailed => 'Couldn’t open camera. Try “From photos” or “Paste pairing link”.';

  @override
  String get remotePairSystemScan => 'Scan';

  @override
  String get remotePairSystemScanHint => 'Uses the system scanner; also supports picking a screenshot';

  @override
  String get remotePairReading => 'Reading the pairing code…';

  @override
  String get remotePairConfirmTitle => 'Connect to this computer?';

  @override
  String get remotePairComputer => 'Computer';

  @override
  String get remotePairServer => 'Server';

  @override
  String get remotePairFingerprint => 'Computer fingerprint';

  @override
  String get remotePairFingerprintHint => 'Make sure this matches the fingerprint in your computer’s Remote plugin.';

  @override
  String get remotePairConfirm => 'Yes, pair this computer';

  @override
  String get remotePairNotThis => 'Not this one, scan again';

  @override
  String get remotePairClaiming => 'Getting a verification code…';

  @override
  String get remotePairCodeTitle => 'Enter this 8-digit code on the computer';

  @override
  String remotePairCodeSemantics(String digits) {
    return 'Verification code $digits';
  }

  @override
  String get remotePairCodeHint =>
      'Enter it in your computer’s Remote plugin and click “Confirm binding”. Nothing else needed here.';

  @override
  String get remotePairOneAttempt => 'One shot only: a wrong code voids this pairing, and you’ll need a new QR code.';

  @override
  String remotePairWaiting(String countdown) {
    return 'Waiting for the computer · $countdown left';
  }

  @override
  String get remotePairApproved => 'The computer confirmed. Finishing…';

  @override
  String get remotePairCodeExpired => 'The code expired. Show a new pairing code on the computer.';

  @override
  String remotePairConnecting(String name) {
    return 'Paired. Connecting to $name…';
  }

  @override
  String get remotePairFailedTitle => 'Couldn’t pair';

  @override
  String remotePairOtherServerBody(String server) {
    return 'This QR code is from $server, not your current Remote server.\n\nSwitch and continue? Both sign-ins stay saved.';
  }

  @override
  String get remotePairSwitchServer => 'Switch server and continue';

  @override
  String get remotePairScanAgain => 'Scan again';

  @override
  String get remotePairErrInvalidCode => 'That isn’t a DSH Go pairing code';

  @override
  String get remotePairErrOtherServer => 'This code is from another Remote server';

  @override
  String get remotePairErrUnsupported => 'This Remote server doesn’t support pairing by scanning yet';

  @override
  String get remotePairErrExpired => 'QR code expired or already used. Generate a new one on your computer.';

  @override
  String get remotePairErrCodeRejected =>
      'Wrong code entered, so this pairing is void. Generate a new QR code on your computer.';

  @override
  String get remotePairErrCancelled => 'Pairing cancelled';

  @override
  String get remotePairErrAccountConflict =>
      'This phone is signed in to a different Remote account than your computer.\n\nYour current sign-in is unchanged. Sign out of Remote first to switch.';

  @override
  String get remotePairErrIdentity => 'Device mismatch—pairing stopped. Generate a new QR code on your computer.';

  @override
  String get remotePairErrHostLimit => 'This account has reached its computer limit';

  @override
  String get remotePairErrNetwork => 'Can’t reach the Remote server. Check your network and try again.';

  @override
  String get remotePairErrFailed => 'Pairing didn’t finish. Scan again.';

  @override
  String remotePairSwitchFailedTitle(String name) {
    return 'Paired with $name';
  }

  @override
  String get remotePairSwitchFailedBody => 'Couldn’t switch to it yet. Retry or select it under “Remote hosts”.';

  @override
  String get remotePairDone => 'Done';

  @override
  String get remotePairErrPinSave =>
      'Paired, but couldn’t save the computer’s fingerprint. Generate a new QR code and scan again.';

  @override
  String get stateWorkspaceFilesHint => 'Files uploaded to the current workspace:';

  @override
  String get stateRemoteUploadNameInvalid =>
      'The host rejected the filename. Shorten it or remove special characters and try again.';

  @override
  String get stateRemoteUploadWorkspaceUnavailable => 'This chat has no writable working directory';

  @override
  String get stateRemoteUploadWorkspaceChanged => 'The working directory changed. Check it before uploading again.';

  @override
  String get stateRemoteUploadLimit => 'The host refused the upload. Check the file size or try again later.';

  @override
  String get stateRemoteUploadUnsupported =>
      'This host does not support file uploads. Update its Remote plugin and reconnect.';

  @override
  String get stateRemoteUploadTooLarge => 'The file exceeds the remote upload protocol\'s size limit';

  @override
  String get remoteWebTitle => 'DSH Web';

  @override
  String get remoteWebOpening => 'Opening DSH Web…';

  @override
  String get remoteWebFailed => 'Couldn’t open DSH Web';

  @override
  String get remoteWebRefresh => 'Refresh home page';

  @override
  String get remoteWebBusy => 'Too many people are using this right now. Please try again later.';

  @override
  String get remoteWebPairingRequired => 'Connection authorization expired. Reconnect or pair the Host again.';

  @override
  String get remoteWebHostNotReady =>
      'The Host web page is not ready. Start DSH Web and update the Remote plugin to 0.6.6 or later.';

  @override
  String get remoteWebReconnect => 'Disconnected. Reconnect to the Host before reopening.';

  @override
  String get remoteWebUnsafeUrl =>
      'The web address could not be verified. Opening was stopped. Check the Host configuration.';

  @override
  String get remoteWebExchangeRejected => 'Access verification failed. Try again.';

  @override
  String get remoteWebSessionExpired => 'The web connection expired. Try again.';

  @override
  String get remoteWebPlatformUnavailable =>
      'This platform does not yet support this web entry. Use the native remote interface.';

  @override
  String get remoteWebTryAgain => 'Temporarily unable to open the page. Check the Host connection and try again.';

  @override
  String get remoteWebUnavailable => 'Temporarily unable to open. Please try again later.';

  @override
  String get riskDontShowAgain => 'Don’t show again';

  @override
  String get riskAskAi => 'Not sure? Ask AI';

  @override
  String get riskConfirmAlwaysAction => 'Skip confirmation';

  @override
  String get riskFullAccessAction => 'Turn on Full access';

  @override
  String get riskAutoReviewAction => 'Turn on Auto review';

  @override
  String get riskAllowForChatTitle => 'Allow everything in this chat?';

  @override
  String get riskAllowForChatBody =>
      'Commands and changes in this chat run without asking. Turn it off above the message box anytime.';

  @override
  String get riskAllowForChatAction => 'Allow all';

  @override
  String get askAiTooltip => 'Ask AI';

  @override
  String get askAiHelpTitle => 'Help';

  @override
  String get askAiHelpSubtitle => 'Ask AI about anything here';

  @override
  String askAiAboutApp(String question) {
    return 'About the DSH Go app: $question';
  }

  @override
  String askAiWithGuide(String question) {
    return 'About the DSH Go app: $question\nPlease answer from the attached guide.';
  }

  @override
  String get askAiNoGuide => 'This host doesn’t have the DSH Go guide, so answers may be off';

  @override
  String get askAiQuestionOverview => 'What can DSH Go do, and where should I start?';

  @override
  String get askAiQuestionPhoneControl => 'How does phone control work, and what are the risks?';

  @override
  String get askAiQuestionPhoneAlways =>
      'What changes with “Always skip confirmation” in phone control, and how is it riskier than asking each time?';

  @override
  String get askAiQuestionAppRules =>
      'What is the app list in phone control for, and what are the risks of allowing banking and payment apps?';

  @override
  String get askAiQuestionFullAccess => 'What happens with full access on, and what are the risks?';

  @override
  String get askAiQuestionPhoneFiles =>
      'With “Access phone files” on, which files can AI read and change, and how do I turn it off?';

  @override
  String get askAiQuestionAllowForChat => 'What does “Allow for chat” let through, and how do I turn it off?';

  @override
  String get askAiQuestionPlugins => 'What can plugins do, and what should I watch for with third-party ones?';

  @override
  String get askAiQuestionRemote =>
      'How do I connect my own computer or server, and how is that different from this phone?';

  @override
  String get rootStopWaiting => 'Stopping the current engine and waiting for its supervisor to confirm exit.';

  @override
  String get rootStopSlow =>
      'Stop has not completed: the supervisor has not confirmed exit. No restart or lock removal was requested.';

  @override
  String get rootCleanupRetry => 'The previous Root session is still closing. One automatic retry in 20 seconds.';

  @override
  String get rootCleanupBlocked =>
      'The previous Root session may still be active. Try again later. Keep the lock and your data intact.';

  @override
  String get rootRestartWaiting =>
      'Waiting for the old engine and its supervisor to exit. Restart follows confirmed cleanup.';

  @override
  String get rootRestartTimeout =>
      'This restart expired and will not start another engine. Cleanup is still pending; keep the lock and data in place.';

  @override
  String get rootRestartReview =>
      'The supervisor did not confirm cleanup. No new engine was started. Review the stop log; do not remove the lock or reset data.';

  @override
  String get rootRestartCancel => 'Cancel restart';

  @override
  String get rootRestartCheck => 'Recheck';

  @override
  String get rootRestartNotConfirmed =>
      'The restart request was not confirmed. Checking status without another stop or start.';

  @override
  String get phoneRuntimeUpgradeBase =>
      'Update paused: the new engine may not match your Linux environment. Everything you installed is intact.\n\nMake a full backup and contact the maintainer to migrate—don’t reset or uninstall the app.';

  @override
  String get phoneRuntimeUpgradeManifest =>
      'Couldn’t verify the runtime update manifest. Update paused and your environment is intact. Check the APK and contact the maintainer—don’t reset.';

  @override
  String get phoneRuntimeUpgradeInterrupted =>
      'Runtime upgrade was interrupted; your data and recovery files are safe. Try installing again—if it still fails, export diagnostics for the maintainer without resetting or deleting recovery folders.';

  @override
  String get phoneRuntimeUpgradeSymlink =>
      'Update paused because a system path uses a custom symlink. Your environment is intact—back it up and contact the maintainer.';

  @override
  String get phoneRuntimeUpgradeRunning =>
      'Engine or leftover processes are still stopping, so the update hasn’t started. Stop the local engine, wait for cleanup, and retry—no need to reset.';

  @override
  String get schemaDocumentationTitle => 'Field descriptions';

  @override
  String get schemaDocumentationOverview => 'Overview';

  @override
  String get schemaDocumentationEach => 'Each item';

  @override
  String schemaDocumentationPosition(int position) {
    return 'Item $position';
  }

  @override
  String schemaDocumentationOption(int option) {
    return 'Option $option';
  }

  @override
  String get searchApiKey => 'API Key';

  @override
  String get searchNeedsLocal => 'Available on this phone\'s engine';

  @override
  String get searchNeedsPhoneControl => 'Available once phone control is on';

  @override
  String get searchNeedsNativeUi => 'Available in the native interface';

  @override
  String get searchNeedsEngineField => 'Available when the host has it';

  @override
  String get searchNeedsAnimations => 'Available with animations on';

  @override
  String get searchNeedsWorkshop => 'This build doesn\'t include the Workshop';

  @override
  String get searchNeedsChat => 'Available with a chat open';

  @override
  String get searchKwTheme => 'appearance,colors,colours,accent,icons';

  @override
  String get searchKwPets => 'pet,pets,companion,whale,overlay';

  @override
  String get searchKwPerformance => 'battery,smooth,lag,lite,full,speed';

  @override
  String get searchKwVoice => 'speech recognition,dictation,microphone,mic,voice,read aloud,voice call,call,TTS,speech';

  @override
  String get searchKwVoiceReading => 'read aloud,reading voice,TTS,voice,Stella,Tide,speech';

  @override
  String get searchKwNotifications => 'alerts,push,banner,sound';

  @override
  String get searchKwReplyPrefs => 'about me,style,tone,instructions,AGENTS.md';

  @override
  String get searchKwSharedLinks => 'links,share,shared,public link';

  @override
  String get searchKwPhone => 'accessibility,automation,tap,control phone';

  @override
  String get searchKwAppRules => 'apps,blocklist,allowlist,deny,app list';

  @override
  String get searchKwDnd => 'dnd,shizuku,sui,root,adb,background';

  @override
  String get searchKwEngine => 'engine,runtime,start,stop,restart,DSH';

  @override
  String get searchKwBackground => 'keep alive,background activity,battery optimization,autostart,killed';

  @override
  String get searchKwSystemAccess =>
      'permissions,grant,overlay,display over other apps,accessibility,background pop-ups,microphone,file access,notification permission,restricted settings';

  @override
  String get searchKwDiagnostics => 'logs,troubleshoot,report,bug,errors';

  @override
  String get searchKwModels => 'model providers,providers,provider,switch model,OpenRouter,ChatGPT,Claude';

  @override
  String get searchKwEngineParams => 'engine settings,advanced,parameters,subagent,commands';

  @override
  String get searchKwSubagent => 'subagent settings,depth,concurrency,subtasks';

  @override
  String get searchKwAgentLoop => 'loop,parallel,tool calls';

  @override
  String get searchKwShell => 'commands,timeout,output,terminal,shell,bash';

  @override
  String get searchKwWebSearch => 'search,internet,browse,api key';

  @override
  String get searchKwGeneral => 'general,web settings';

  @override
  String get searchKwPluginInventory => 'inventory,installed plugins,bundles';

  @override
  String get searchKwPlugins => 'extensions,market,install,marketplace';

  @override
  String get searchKwAllFeatures => 'features,catalog,everything';

  @override
  String get searchKwAccount => 'account,balance,top up,sign in,sign out,api key,usage,DeepSeek';

  @override
  String get searchKwRemote => 'remote,ssh,computer,server,DSH Remote,connect';

  @override
  String get searchKwPermission => 'permissions,approval,don\'t ask,read only,full access,auto-run commands';

  @override
  String get searchKwAgentPresets => 'presets,mode,agent mode';

  @override
  String get searchKwUiMode => 'native,web,web mode,interface';

  @override
  String get searchKwLanguage => 'chinese,english,locale';

  @override
  String get searchKwAutoCommands => 'don\'t ask,auto approve,full access,no confirmation';

  @override
  String get searchKwPhoneFiles => 'storage,files,downloads,photos';

  @override
  String get searchKwVisualReplies => 'charts,cards,visual,options';

  @override
  String get searchKwTextSize => 'font,font size,text size,larger text';

  @override
  String get searchKwTableTint => 'table,tint,header,stripe,row,background';

  @override
  String get searchKwFoldTurns => 'collapse,fold,steps';

  @override
  String get searchKwWebPhoneLayout => 'web phone layout,layout';

  @override
  String get searchKwShareConfig => 'share,export,share code,config';

  @override
  String get searchKwOpenWeb => 'web,browser,web ui';

  @override
  String get searchKwSafeMode => 'safe mode,leave safe mode,troubleshoot';

  @override
  String get searchKwVersion => 'version,about,build';

  @override
  String get searchKwUpdate => 'update,upgrade,new version';

  @override
  String get searchKwUpdateAuto => 'auto update,updates';

  @override
  String get searchKwHelp => 'help,guide,ask ai,how to';

  @override
  String get searchKwCommunity => 'group,forum,feedback,chat group';

  @override
  String get searchKwStar => 'github,star';

  @override
  String get searchKwLicenses => 'license,open source';

  @override
  String get searchKwDarkMode => 'dark,light,dark mode,night,theme,system,appearance';

  @override
  String get searchKwAccent => 'color,colour,accent,palette,wallpaper';

  @override
  String get searchKwTileStyle => 'icon style,tiles';

  @override
  String get searchKwAppIcon => 'launcher icon,icon';

  @override
  String get searchKwPetSize => 'pet size';

  @override
  String get searchKwPetQuiet => 'quiet,pet quiet';

  @override
  String get searchKwPetOutside => 'overlay,floating pet,outside app';

  @override
  String get searchKwPetDisplayWhen => 'pet display,when to show';

  @override
  String get searchKwPetFade => 'fade,dim,transparent,always visible';

  @override
  String get searchKwPetOverlayShows => 'floating companion,room companion,pixel pet,live2d';

  @override
  String get searchKwPetOverlayFraming => 'framing,full body,half body';

  @override
  String get searchKwWorkshop => 'workshop,download pets,download companions,share pets,submit';

  @override
  String get searchKwBlur => 'blur,glass,frosted';

  @override
  String get searchKwAnimations => 'animation,motion,reduce motion';

  @override
  String get searchKwFluidMotion => 'fluid,spring,bounce,glow,smooth';

  @override
  String get searchKwMotionDetails => 'motion details,progressive blur,shimmer,scramble,toolbar';

  @override
  String get searchKwNotifyEnabled => 'notifications on,turn off notifications';

  @override
  String get searchKwNotifyDone => 'reply done,finished';

  @override
  String get searchKwNotifyFailed => 'error,failed,stopped';

  @override
  String get searchKwNotifyApproval => 'approval,waiting for you';

  @override
  String get searchKwNotifyQuestion => 'question,asks you';

  @override
  String get searchKwNotifyLive =>
      'dynamic island,live update,live activity,status bar chip,now bar,live alerts,lock screen progress';

  @override
  String get searchKwNotifySystem => 'sound,banner,lock screen,system';

  @override
  String get searchKwPhoneConfirm => 'don\'t ask,confirm,always ask,no confirmation';

  @override
  String get searchKwPhoneAutoCollapse => 'floating bar,collapse,bubble';

  @override
  String get searchKwPhoneEdgeGlow => 'edge glow,glow,light,effect,border';

  @override
  String get searchKwPhoneSystemIsland => 'island,dynamic island,live updates,floating bar,capsule';

  @override
  String get searchKwPhoneReturn => 'return,come back';

  @override
  String get searchKwPhoneBackgroundGuide => 'background confirmation,return';

  @override
  String get searchKwAutoStart => 'auto start,launch';

  @override
  String get searchKwAutoSafe => 'safe mode,automatic safe mode';

  @override
  String get searchKwEngineReset => 'reset,wipe,restore';

  @override
  String get searchKwEngineUninstall => 'uninstall,remove,free space';

  @override
  String get searchKwWorkspaceRecovery => 'workspace,index,recovery,rescue,missing chats,chats won\'t open';

  @override
  String get searchKwWorkspaceShare => 'workspace sharing,SAF,DocumentsProvider,folder,MT Manager,external access';

  @override
  String get searchKwRootMaintenance => 'rootfs,maintenance mode,repair,libc,SAF,lock startup,chroot';

  @override
  String get searchKwOpenDocumentsUi => 'file manager,mount,SAF,Material Files,MT Manager,DocumentsUI';

  @override
  String get searchKwAddProvider => 'add model,new provider,custom model,base url';

  @override
  String get searchKwSubagentDepth => 'depth,levels';

  @override
  String get searchKwParallelCalls => 'parallel,concurrent calls';

  @override
  String get searchKwCommandTimeout => 'timeout,time limit';

  @override
  String get searchKwWebSearchKey => 'search key,web search key';

  @override
  String get searchKwChatLogUpload => 'privacy,logs,upload logs,telemetry';

  @override
  String get searchKwPairComputer => 'computer,desktop,scan,pair,qr,lan';

  @override
  String get searchKwAddSshHost => 'ssh,add host,connect computer';

  @override
  String get searchKwRemoteAutoConnect => 'auto connect,on launch';

  @override
  String get searchKwPermissionCurrent => 'allow for this chat,this chat';

  @override
  String get searchKwPermissionDefault =>
      'default permission,read only,workspace,full access,auto-run commands,don\'t ask';

  @override
  String get searchSettingsHint => 'Search settings';

  @override
  String get searchSuggestDark => 'Dark mode';

  @override
  String get searchSuggestBackground => 'Background';

  @override
  String get searchSuggestPermission => 'Permissions';

  @override
  String get searchSuggestTextSize => 'Text size';

  @override
  String get searchCommon => 'Common';

  @override
  String get searchRecent => 'Recent';

  @override
  String get searchFeatures => 'Features';

  @override
  String get searchNoResults => 'No matching settings';

  @override
  String searchAskAi(String query) {
    return 'Ask AI: “$query”';
  }

  @override
  String get searchKwPersonalization => 'personalization,preferences,style';

  @override
  String get searchKwInterface => 'native,web,web mode,web app,general';

  @override
  String get searchKwPrivacy => 'privacy,data,logs,sharing,statistics';

  @override
  String get searchKwAbout => 'about,version,update,licenses,dsh-go,dsh pocket';

  @override
  String get searchKwPhoneConfirmEntry => 'confirmation,phone control,don\'t ask';

  @override
  String get searchKwWebCodingView => 'coding view,work view,web';

  @override
  String get searchKwWebCollapse => 'work steps,collapse,web';

  @override
  String get searchKwWebBusySend => 'send,queue,while AI works';

  @override
  String get searchKwPluginsMarket => 'plugin market,install plugins,marketplace';

  @override
  String get searchKwUsageStats => 'statistics,stats,usage data,analytics,telemetry,anonymous,privacy,data';

  @override
  String get searchKwQuickPanel => 'swipe,left swipe,shortcuts,gesture,quick panel,quick access';

  @override
  String get searchNeedsSlimShown => 'Put away in Simple mode';

  @override
  String get searchKwSlimMode =>
      'simple,simplify,hide,declutter,too many features,bloat,companion,room,tavern,pet,workshop,community,forum';

  @override
  String get searchKwUiFont => 'font,interface font,body text,typeface';

  @override
  String get searchKwMonoFont => 'font,monospace,code font,terminal font';

  @override
  String get searchKwAgents => 'agents,Claude,Codex,Antigravity,agy,external agent,agent sign-in,permission mode';

  @override
  String get searchKwAgentChannels =>
      'custom channel,third-party channel,relay,aggregator,API key,official sign-in,OAuth,local gateway,switch channel';

  @override
  String get selfUpdateTransport => 'Installation route';

  @override
  String get selfUpdateSystem => 'Normal installation (default)';

  @override
  String get selfUpdateShizuku => 'Shizuku';

  @override
  String get selfUpdateAdb => 'Local ADB';

  @override
  String get selfUpdateSecurityNote =>
      'All routes follow APK signature and system security rules; scans may still run. Root isn’t supported, and failed routes won’t switch automatically.';

  @override
  String get selfUpdateNativeConfirm =>
      'Installs only verified updates for this app, with system confirmation still required. Authorizing Shizuku doesn’t approve installation, and Phone control can stay off.';

  @override
  String get selfUpdateAuthorize => 'Request Shizuku authorization for updates';

  @override
  String get selfUpdateRefresh => 'Refresh transport status';

  @override
  String selfUpdateShizukuStatus(String status) {
    return 'Shizuku: $status';
  }

  @override
  String get selfUpdateReady => 'Authorized';

  @override
  String get selfUpdatePermissionRequired => 'Install, start, and authorize Shizuku first';

  @override
  String get selfUpdateUnsupportedIdentity =>
      'Supports shell UID 2000 only; root and other identities aren’t supported';

  @override
  String get selfUpdateAdbHint =>
      'Uses this phone’s wireless-debugging pairing and connects only on Install—no need to enable Phone control or AI Shell. Pairing codes and ports are never saved or logged.';

  @override
  String get selfUpdatePairing => 'Open Android Shell pairing guidance';

  @override
  String get selfUpdateAdbPaired => 'Local ADB paired';

  @override
  String get selfUpdateAdbNotPaired => 'Local ADB not paired';

  @override
  String get selfUpdatePendingTitle => 'Verifying installation outcome';

  @override
  String get selfUpdatePendingMessage =>
      'Installation may still be running (no auto-retry or route switch). Check system prompts, then refresh the installed status.';

  @override
  String get selfUpdateUnknownTitle => 'Installation outcome unknown';

  @override
  String get selfUpdateUnknownMessage =>
      'A timeout or disconnect doesn’t mean it failed (no auto-retry or route switch). Check the actual installed status first.';

  @override
  String get selfUpdateReadResult => 'Read actual installed state';

  @override
  String get selfUpdateVerifiedTitle => 'Installed version verified';

  @override
  String selfUpdateVerifiedVersion(String version, int code) {
    return 'Verified at $version (build $code).';
  }

  @override
  String get selfUpdateFailedTitle => 'Installation did not complete';

  @override
  String get selfUpdateFailedMessage =>
      'Installation failed. Check the system prompt and error code, then pick an installation route to retry.';

  @override
  String selfUpdateErrorCode(String code) {
    return 'Error code: $code';
  }

  @override
  String get selfUpdateEndWaiting => 'End this wait';

  @override
  String get selfUpdateEndWaitingNote =>
      'Only end waiting once the system is done. This clears our wait state without cancelling the system install or auto-retrying; reinstalling still needs confirmation.';

  @override
  String get backupRecordFailed =>
      'Couldn’t save the restore record locally. Note the conversation ID above and check the target host—don’t import again.';

  @override
  String get backupSearchKeywords => 'backup,restore,migrate,copy conversations,sync';

  @override
  String get backupTitle => 'Conversation backups';

  @override
  String get backupHint =>
      'Save chats to this phone and restore them to any host’s workspace. Restoring creates a new chat without attachments, source files, or cross-chat links.';

  @override
  String get backupCancelled => 'Cancelled. Previously saved backups are still ready to use.';

  @override
  String get backupUnknown =>
      'Restore outcome unknown (won’t auto-retry). Reconnect to the target host to check, or verify there directly.';

  @override
  String backupPartial(String id) {
    return 'The host created a chat (ID: $id), but its history may be incomplete. Check it before importing again.';
  }

  @override
  String backupFailed(String code) {
    return 'Failed ($code). Check your connection or storage and try again.';
  }

  @override
  String backupSaved(int count) {
    return 'Saved $count backups.';
  }

  @override
  String backupSavedCloseFailed(int count) {
    return 'Saved $count backups. The source export session didn’t close cleanly and will release on disconnect or idle.';
  }

  @override
  String backupRestoreConfirm(String title, String workspace) {
    return 'Restore “$title” into “$workspace”? Creates a new chat without overwriting existing history.';
  }

  @override
  String backupRestored(String id) {
    return 'Restored. New conversation: $id';
  }

  @override
  String backupRestoredDetached(String id) {
    return 'Restored, but not linked to the workspace (ID: $id). Find it on the target host—don’t import again.';
  }

  @override
  String get backupOriginalDevice => 'Reconnect with the original Remote device identity to check the result.';

  @override
  String get backupStorageFailed =>
      'Can’t read backups. Check app storage and system keys; existing backups are untouched.';

  @override
  String get backupConnectHost => 'Connect a paired Remote host to back up or restore.';

  @override
  String get backupNoWorkspace => 'Loading host workspaces… Create one on the host if none exist.';

  @override
  String get backupWorkspace => 'Entire workspace';

  @override
  String get backupToPhone => 'Back up to phone';

  @override
  String get backupExportUnsupported => 'This host doesn’t support export yet. Update its Remote plugin.';

  @override
  String get backupImportUnsupported => 'This host doesn’t support restore yet. Update its Remote plugin.';

  @override
  String get backupPending => 'Restores to check';

  @override
  String get backupCheck => 'Check';

  @override
  String get backupAcknowledge => 'Checked on the target';

  @override
  String get backupAcknowledgeConfirm =>
      'Already verified on the target? Clearing this lets you import again manually, which may create a duplicate chat.';

  @override
  String get backupOnPhone => 'Backups on this phone';

  @override
  String get backupEmpty => 'No backups yet. They live only on this phone and are removed if you uninstall the app.';

  @override
  String get backupRestore => 'Restore to current workspace';

  @override
  String get backupDeleteConfirm =>
      'Delete this local backup and its restore records? The chat on your host stays safe.';

  @override
  String get shellDeletePermanently => 'Delete permanently';

  @override
  String get shellDeleteNoUndo => 'Cannot be undone; this is not archive';

  @override
  String get shellDeleteChecking => 'Checking whether this host supports permanent deletion…';

  @override
  String get shellDeleteUnsupported => 'Permanent deletion isn’t supported on this host. Use Archive instead.';

  @override
  String get shellDeleteUnavailable =>
      'Permanent deletion is unavailable. Reconnect or update the host (nothing was archived).';

  @override
  String shellDeleteChatConfirmation(String title) {
    return 'Permanently delete “$title”?';
  }

  @override
  String shellDeleteChatsConfirmation(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Permanently delete $count chats?',
      one: 'Permanently delete 1 chat?',
    );
    return '$_temp0';
  }

  @override
  String get shellDeleteWarning =>
      'Permanently deletes the selected chats and their subagent chats. This can’t be undone.\n\nWorking folders, files, forks, shared attachments, and cloud shares stay intact (remove cloud shares separately). Running or scheduled chats will be skipped.';

  @override
  String get shellDeleteOwnerChanged => 'Host or connection changed. Cancel and start deletion again.';

  @override
  String get shellDeletingChats => 'Deleting chats…';

  @override
  String shellChatsDeleted(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Permanently deleted $count chats',
      one: 'Permanently deleted 1 chat',
    );
    return '$_temp0';
  }

  @override
  String shellDeletePartial(int deleted, int failed) {
    String _temp0 = intl.Intl.pluralLogic(
      deleted,
      locale: localeName,
      other: 'Deleted $deleted chats',
      one: 'Deleted 1 chat',
    );
    String _temp1 = intl.Intl.pluralLogic(failed, locale: localeName, other: '$failed failed', one: '1 failed');
    return '$_temp0; $_temp1';
  }

  @override
  String get shellDeleteRunning => 'Stop running work first (including active and scheduled tasks).';

  @override
  String get shellDeleteRelated => 'Blocked by host: this chat still has scheduled tasks.';

  @override
  String get shellDeleteWriterHeld => 'Another process is using this chat. Close it there and retry.';

  @override
  String get shellDeleteNotFound => 'This chat is no longer on the host. Refresh the list.';

  @override
  String get shellDeleteConnectionLost => 'Connection lost—deletion unconfirmed. Refresh the chat list first.';

  @override
  String get shellDeleteArchivePending => 'Archive is pending. Finish or undo it before deleting.';

  @override
  String get shellDeleteInventoryChanged => 'The chat list changed. Refresh and select again.';

  @override
  String get shellDeleteProtocolError => 'Deletion unconfirmed. Refresh the chat list to check.';

  @override
  String get shellDeleteNotAttempted => 'Not deleted yet. Check the chat list and retry.';

  @override
  String get shellDeleteFailed => 'Host couldn’t confirm deletion. Refresh before retrying.';

  @override
  String get sessionModelWake => 'Wake this session and load models';

  @override
  String get sessionModelRefresh => 'Refresh current model';

  @override
  String get sessionModelDormant =>
      'This member has no active session. Check or change the model when it starts working.';

  @override
  String get sessionModelUnknown => 'Current model unconfirmed';

  @override
  String get sessionModelMismatch => 'Could not confirm the switch. Refresh to check the current model.';

  @override
  String get sessionModelUnavailable => 'Cannot read models for this session. Check the connection and host support.';

  @override
  String get sessionModelScope => 'Only this session changes. A response in progress may still use the previous model.';

  @override
  String get agentEffortUnconfirmed =>
      'Could not confirm the thinking level switch. Refresh to check the current level.';

  @override
  String get setupAppearanceTitle => 'Choose a look';

  @override
  String get setupAppearanceMessage => 'You can change this anytime in Settings';

  @override
  String get setupLightMode => 'Lightweight mode';

  @override
  String get setupCapsulePreparing => 'Preparing runtime';

  @override
  String setupCapsuleProgress(int percent) {
    return 'Runtime $percent%';
  }

  @override
  String setupCapsuleProgressSemantics(int percent) {
    return 'Preparing the runtime, $percent% done';
  }

  @override
  String get setupCapsuleReady => 'Runtime ready';

  @override
  String get setupCapsuleFailed => 'Install failed';

  @override
  String get setupWaitingBody => 'Continues on its own when ready';

  @override
  String get setupNotifyWhenDone => 'We’ll notify you when it’s done';

  @override
  String get setupAwaitSignIn => 'DeepSeek sign-in opens when it’s ready';

  @override
  String get shellApiKeyPrefixWarning => 'DeepSeek keys usually start with sk-. Check it was copied right.';

  @override
  String get shellApiKeyIncompleteWarning => 'This key looks incomplete. Check you copied it all.';

  @override
  String get shellBrowserUrlCopied => 'Couldn’t open your browser. URL copied.';

  @override
  String get shellSaveTryAgain => 'Couldn’t save. Try again.';

  @override
  String get shellApiKeyUpdated => 'API key updated';

  @override
  String get shellReplaceApiKey => 'Replace API key';

  @override
  String get shellEnterApiKey => 'Enter API key';

  @override
  String get shellApiKeyBilling => 'Billed by the DeepSeek platform based on usage';

  @override
  String get shellSaving => 'Saving';

  @override
  String get shellSaveContinue => 'Save and continue';

  @override
  String get shellSetUpLater => 'Set up later';

  @override
  String get shellClearField => 'Clear';

  @override
  String get shellShow => 'Show';

  @override
  String get shellApiKeyEncrypted => 'Encrypted on this phone';

  @override
  String get shellGetApiKey => 'Get API key';

  @override
  String get shellConnectDeepSeek => 'Connect DeepSeek';

  @override
  String get shellConnectDeepSeekMessage => 'Sign in to DeepSeek to start. No API key needed.';

  @override
  String get shellAccountSignInUnsupported => 'This engine doesn’t support account sign-in';

  @override
  String get shellSignInDeepSeek => 'Sign in with DeepSeek';

  @override
  String get shellUseApiKey => 'Use API key';

  @override
  String get shellOtherProviders => 'Other providers';

  @override
  String shellOnboardingStep(int step, int steps) {
    return 'Step $step of $steps';
  }

  @override
  String get shellRuntimeUpdating => 'Updating runtime';

  @override
  String get shellRuntimePreparing => 'Preparing runtime';

  @override
  String get shellRuntimeReady => 'Ready';

  @override
  String get shellRuntimeIncomplete => 'Installation incomplete';

  @override
  String get shellRuntimeFilesKept => 'Your chats and files stay';

  @override
  String get shellRuntimeFirstSetup => 'First setup takes a minute or two';

  @override
  String get shellRuntimeContinuing => 'Continuing shortly';

  @override
  String get shellRuntimeRestoreFailed => 'Couldn’t restore saved content';

  @override
  String get shellRuntimeExtractFailed => 'Couldn’t extract files';

  @override
  String get shellInstallLogs => 'Installation logs';

  @override
  String get shellRuntimeLocalOnly => 'Everything runs on this phone';

  @override
  String get shellRuntimeContinueWithoutKept => 'Continue without restoring';

  @override
  String get shellRuntimeAlmostDone => 'Almost done';

  @override
  String shellRuntimeSecondsRemaining(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'About $count seconds',
      one: 'About 1 second',
    );
    return '$_temp0';
  }

  @override
  String shellRuntimeMinutesRemaining(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'About $count minutes',
      one: 'About 1 minute',
    );
    return '$_temp0';
  }

  @override
  String get shellEngineLogs => 'Engine logs';

  @override
  String get shellWelcomeMessage => 'The DeepSeek agent,\nin your pocket';

  @override
  String get shellGetStarted => 'Start';

  @override
  String get shellOfficialChannelsTitle => 'Get DSH Pocket';

  @override
  String get shellOfficialChannelsMessage =>
      'This is an unofficial Root edition of DSH Go. Download the APK from the GitHub releases page below.';

  @override
  String get shellOfficialDownloadSection => 'Source and updates';

  @override
  String get shellOfficialGithubRepo => 'DSH Pocket source';

  @override
  String get shellOfficialWebsite => 'Download latest APK';

  @override
  String shellOfficialAuthorSection(String author) {
    return 'Maintainer · $author';
  }

  @override
  String get shellOfficialChannelsContinue => 'I understand, continue';

  @override
  String get shellUsagePrivacyNotice => 'Use and privacy notice';

  @override
  String get shellUsageTermsTitle => 'Open-source license and use';

  @override
  String get shellUsageTermsBody =>
      'DSH Pocket is an unofficial open-source app built on DeepSeek Harness (AGPL-3.0). Models, remote hosts, and plugins use their own terms.';

  @override
  String get shellUsageDisclaimerTitle => 'Risks and disclaimer';

  @override
  String get shellUsageDisclaimerBody =>
      'AI can make mistakes. Review key actions before running commands, editing files, or controlling your phone, and grant only needed permissions. Provided as is where permitted by law, without limiting your statutory rights.';

  @override
  String get shellUsagePrivacyTitle => 'Privacy notice';

  @override
  String get shellUsagePrivacyBody =>
      'Running the engine locally doesn’t mean the model is offline. Cloud models, remote hosts, and third-party plugins may send data to those services; features like screen reading may also send screen content to your model.';

  @override
  String get shellUsagePrivacyStats =>
      'Anonymous usage stats are on by default and never include chats, files, or account info. Turn them off in Settings › Privacy & Sharing.';

  @override
  String get shellUsagePrivacyAndroid =>
      'Android still reports basic daily activity even with anonymous stats off. Text recognition and QR pairing use Google ML Kit, which may send its own metrics to Google regardless of this switch.';

  @override
  String get shellSearchChats => 'Search chats';

  @override
  String get shellCollapseChatList => 'Collapse chat list';

  @override
  String get shellExpandChatList => 'Expand chat list';

  @override
  String get shellChatList => 'Chats';

  @override
  String get shellChatDetails => 'Chat details';

  @override
  String get shellCollapseDetails => 'Collapse details';

  @override
  String get shellExpand => 'Expand';

  @override
  String get shellUndo => 'Undo';

  @override
  String shellFolderDeleted(String name) {
    return 'Deleted “$name”';
  }

  @override
  String shellMovedToFolder(String name) {
    return 'Moved to “$name”';
  }

  @override
  String get shellMovedOutOfFolder => 'Moved out of folder';

  @override
  String get shellUnpinFailed => 'Couldn’t unpin. Try again later.';

  @override
  String get shellPinFailed => 'Couldn’t pin. Try again later.';

  @override
  String shellChatsUnpinned(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Unpinned $count chats',
      one: 'Unpinned 1 chat',
    );
    return '$_temp0';
  }

  @override
  String shellChatsPinned(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Pinned $count chats',
      one: 'Pinned 1 chat',
    );
    return '$_temp0';
  }

  @override
  String get shellArchiveFailed => 'Couldn’t archive. Try again later.';

  @override
  String shellChatsStoppedArchived(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Stopped and archived $count chats',
      one: 'Stopped and archived 1 chat',
    );
    return '$_temp0';
  }

  @override
  String shellChatsArchived(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Archived $count chats',
      one: 'Archived 1 chat',
    );
    return '$_temp0';
  }

  @override
  String shellFilterLabel(String label) {
    return 'Filter: $label';
  }

  @override
  String get shellFolders => 'Folders';

  @override
  String get shellNoRunningChats => 'No running chats';

  @override
  String get shellNoPendingChats => 'No chats need approval';

  @override
  String get shellNoUnreadChats => 'No unread chats';

  @override
  String get shellNoChatsYet => 'No chats yet';

  @override
  String shellFolderLabel(String name) {
    return 'Folder “$name”';
  }

  @override
  String shellFolderChatCount(String name, int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Folder “$name”, $count chats',
      one: 'Folder “$name”, 1 chat',
    );
    return '$_temp0';
  }

  @override
  String get shellSort => 'Sort';

  @override
  String get shellRecentActivity => 'Recent activity';

  @override
  String get shellCreatedTime => 'Date created';

  @override
  String get shellNewFolder => 'New folder';

  @override
  String get shellManageFolders => 'Manage folders';

  @override
  String get shellMultiSelect => 'Select';

  @override
  String get shellFolderNameExists => 'A folder with this name already exists';

  @override
  String get shellEditFolder => 'Edit folder';

  @override
  String get shellFolderMark => 'Mark';

  @override
  String shellFolderColor(int number) {
    return 'Color $number';
  }

  @override
  String get shellMoveToFolder => 'Move to folder';

  @override
  String get shellMoveOutOfFolder => 'Move out of folder';

  @override
  String get shellDeleteFolder => 'Delete folder';

  @override
  String get shellDragToReorder => 'Drag to reorder';

  @override
  String get shellSelectChats => 'Select chats';

  @override
  String shellSelectedCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count selected', one: '1 selected');
    return '$_temp0';
  }

  @override
  String get shellDeselectAll => 'Deselect all';

  @override
  String get shellSelectAll => 'Select all';

  @override
  String get shellUnpin => 'Unpin';

  @override
  String get shellArchive => 'Archive';

  @override
  String get shellCurrentlyRunning => 'Running';

  @override
  String get shellUnread => 'Unread';

  @override
  String get shellPinned => 'Pinned';

  @override
  String get shellEngineNotRunning => 'Engine isn’t running';

  @override
  String shellHostNotConnected(String name) {
    return 'Not connected to “$name” yet';
  }

  @override
  String get shellSearchAfterConnecting => 'Connect to search';

  @override
  String get shellChatsLoadFailed => 'Couldn’t load chats';

  @override
  String get shellBackgroundStartFailed =>
      'Couldn’t start the background service. Keep the app open to stay connected.';

  @override
  String get shellBackgroundTransportRetry =>
      'A model request was retried after a network error while the app was in the background.';

  @override
  String shellSearchHostChats(String name) {
    return 'Search chats on “$name”';
  }

  @override
  String get shellSearchTitlesHint => 'Search titles, including archived chats';

  @override
  String get shellSearchContentHint => 'Search titles and content, including archived chats';

  @override
  String get shellLoadingChatsEllipsis => 'Loading chats…';

  @override
  String get shellNoMatchingChats => 'No matching chats';

  @override
  String get shellSearchDifferentKeywords => 'Try another keyword, or separate words with spaces';

  @override
  String get shellArchived => 'Archived';

  @override
  String get shellRestoreBeforeOpening => 'Restore this archived chat to open it';

  @override
  String get shellRestoreAndOpen => 'Restore and open';

  @override
  String get shellRestoreFailed => 'Couldn’t restore. Try again later.';

  @override
  String get shellSearchingMessages => 'Searching message content…';

  @override
  String get shellHostTitleSearchOnly => 'This host only supports title search';

  @override
  String get shellContentSearchFailed => 'Couldn’t search content. Showing title matches only.';

  @override
  String get shellContentSearchLimit => 'Content search shows the 20 most relevant chats';

  @override
  String get shellMoveToOtherFolder => 'Move to another folder';

  @override
  String get shellArchiveStopsTurn => 'The current turn will stop';

  @override
  String get shellRenameFailed => 'Couldn’t rename. Try again later.';

  @override
  String shellChatStoppedArchived(String title) {
    return 'Stopped and archived “$title”';
  }

  @override
  String shellChatArchived(String title) {
    return 'Archived “$title”';
  }

  @override
  String get shellRenameChat => 'Rename chat';

  @override
  String get shellChatTitle => 'Chat title';

  @override
  String shellUnreadCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count unread', one: '1 unread');
    return '$_temp0';
  }

  @override
  String get shellLoadingChats => 'Loading chats';

  @override
  String get shellWorkspaceNoChats => 'No chats here yet';

  @override
  String get shellWorkspaceNewChatsHint => 'New chats start here. Earlier ones stay put — find them in All chats.';

  @override
  String get shellNewChatsHint => 'New chats appear here';

  @override
  String get shellEngineStarting => 'Engine is starting';

  @override
  String get shellChatsAfterStarting => 'Your chats appear once it starts';

  @override
  String get shellStartEngine => 'Start engine';

  @override
  String get shellEngineStatusHint => 'View status in “Engine”';

  @override
  String shellHostUnreachable(String name) {
    return 'Can’t reach “$name”';
  }

  @override
  String shellHostReconnecting(String name) {
    return 'Reconnecting to “$name”…';
  }

  @override
  String get shellRetryNow => 'Retry now';

  @override
  String shellHostConnecting(String name) {
    return 'Connecting to “$name”…';
  }

  @override
  String get shellHostChatsAfterConnecting => 'This host’s chats appear once connected';

  @override
  String shellCurrentHostLabel(String name, String view) {
    return 'Current host: $name, $view. Switch host';
  }

  @override
  String get shellChatGone => 'This chat is gone';

  @override
  String get shellAccentMist => 'Mist';

  @override
  String get shellAccentDaiqing => 'Teal';

  @override
  String get shellAccentDusk => 'Dusk';

  @override
  String get shellAccentTurquoise => 'Aqua';

  @override
  String get shellAccentAmber => 'Amber';

  @override
  String get shellAccentGraphite => 'Slate';

  @override
  String get shellHideTurnFooter => 'Turn footer';

  @override
  String get shellHideTokenCount => 'Token count';

  @override
  String get shellHideReasoning => 'Thinking';

  @override
  String get shellHideActivityStrip => 'Activity strip';

  @override
  String get shellHideWhaleTail => 'Whale tail';

  @override
  String get shellHideTodoPill => 'To-do bar';

  @override
  String get shellHideGoalBar => 'Goal bar';

  @override
  String get shellToday => 'Today';

  @override
  String get shellThisWeek => 'This week';

  @override
  String get shellEarlier => 'Earlier';

  @override
  String get shellSeatNative => 'Native';

  @override
  String get shellSeatIsland => 'Embedded Web';

  @override
  String get shellSeatWeb => 'Open in DSH Web';

  @override
  String get shellPlugins => 'Plugins';

  @override
  String get shellHeaderActions => 'Header buttons';

  @override
  String get shellAllHidden => 'All hidden';

  @override
  String shellSettingCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count items', one: '1 item');
    return '$_temp0';
  }

  @override
  String get shellQuickActions => 'Quick actions';

  @override
  String get shellSuggestionCards => 'Suggestion cards';

  @override
  String shellSuggestionCardCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count cards', one: '1 card');
    return '$_temp0';
  }

  @override
  String get shellDrawerGroups => 'Drawer groups';

  @override
  String get shellDrawerSort => 'Drawer sort order';

  @override
  String get shellDrawerFilter => 'Drawer filter';

  @override
  String get shellPending => 'Pending';

  @override
  String get shellAll => 'All';

  @override
  String get shellDensity => 'Density';

  @override
  String get shellCompact => 'Compact';

  @override
  String get shellSpacious => 'Spacious';

  @override
  String get shellThemeMode => 'Appearance mode';

  @override
  String get shellAccentColor => 'Accent color';

  @override
  String get shellConfigured => 'Set';

  @override
  String get shellShortcuts => 'Keyboard shortcuts';

  @override
  String get shellConfigFileTooLarge => 'File exceeds 64 KiB';

  @override
  String get shellConfigRootNotObject => 'Top level must be an object';

  @override
  String get shellConfigVersionMissing => 'Missing version';

  @override
  String get shellConfigVersionNotInt => 'version must be an integer';

  @override
  String get shellConfigVersionTooLow => 'version starts at 1';

  @override
  String shellConfigVersionTooHigh(int version) {
    return 'Update the app to use version $version';
  }

  @override
  String get shellConfigNotObject => 'Expected an object';

  @override
  String get shellConfigNotArray => 'Expected an array';

  @override
  String get shellConfigNotString => 'Expected a string';

  @override
  String get shellConfigNotBool => 'Expected true or false';

  @override
  String get shellConfigEmpty => 'Can’t be empty';

  @override
  String get shellConfigUnknownKey => 'Unknown key, ignored';

  @override
  String get shellConfigDuplicateKey => 'Duplicate key, only the last one applies';

  @override
  String get shellConfigDuplicateItem => 'Duplicate, ignored';

  @override
  String shellConfigMissing(String key) {
    return 'Missing $key';
  }

  @override
  String shellConfigTruncated(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Exceeds $count characters, truncated',
      one: 'Exceeds 1 character, truncated',
    );
    return '$_temp0';
  }

  @override
  String shellConfigTooLong(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Exceeds $count characters',
      one: 'Exceeds 1 character',
    );
    return '$_temp0';
  }

  @override
  String shellConfigTooMany(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Up to $count items, extras ignored',
      one: 'Up to 1 item, extras ignored',
    );
    return '$_temp0';
  }

  @override
  String get shellConfigValueNoun => 'value';

  @override
  String shellConfigUnsupportedValue(String noun, String value) {
    return 'Unsupported $noun “$value”';
  }

  @override
  String get shellConfigHeaderItem => 'Expected a button ID or object';

  @override
  String get shellConfigHeaderId => 'IDs can use letters, numbers, and -, starting with a lowercase letter';

  @override
  String get shellConfigIdTaken => 'Duplicate ID';

  @override
  String get shellConfigCommandSlash => 'Command names don’t include /, removed';

  @override
  String get shellConfigCommandName => 'Command names can only use letters, numbers, and : . _ -';

  @override
  String get shellConfigNoNewline => 'Line breaks aren’t allowed';

  @override
  String get shellConfigHttpsOnly => 'Only HTTPS links are supported';

  @override
  String get shellConfigBadUrl => 'Invalid link format';

  @override
  String get shellConfigAccentFormat => 'Use #RRGGBB for colors';

  @override
  String get shellConfigAccentBoth => 'Choose either this or accentPreset; accentPreset used';

  @override
  String get shellConfigKeysFormat => 'Invalid format, for example ctrl+k';

  @override
  String get shellConfigSystemKey => 'System keys aren’t allowed';

  @override
  String get shellConfigNeedModifier => 'Include ctrl or alt';

  @override
  String get shellConfigReservedKey => 'Used by the system or keyboard';

  @override
  String shellConfigDuplicateShortcut(String pointer) {
    return 'Duplicates $pointer';
  }

  @override
  String get shellConfigSlotName => 'Invalid slot name format';

  @override
  String get shellConfigUnknownSlot => 'This slot isn’t in DSH yet, kept for later';

  @override
  String get shellConfigUnseatableSlot => 'Plugins aren’t supported here';

  @override
  String get shellConfigPackageName => 'Invalid package name format';

  @override
  String get shellConfigActionNoun => 'action';

  @override
  String get shellConfigPageNoun => 'page';

  @override
  String get shellConfigButtonNoun => 'button';

  @override
  String get shellConfigIconNoun => 'icon';

  @override
  String get shellConfigNotTextFile => 'Not a text file';

  @override
  String shellJsonPosition(int line, int column, String reason) {
    return 'Line $line, column $column: $reason';
  }

  @override
  String get shellJsonEmptyFile => 'File is empty';

  @override
  String get shellJsonExtraContent => 'Extra content at the end';

  @override
  String get shellJsonIncompleteFile => 'File is incomplete';

  @override
  String get shellJsonCommentsUnsupported => 'Comments aren’t supported';

  @override
  String get shellJsonDoubleQuotes => 'Strings need double quotes';

  @override
  String get shellJsonMissingValue => 'Missing a value here';

  @override
  String shellJsonUnknownContent(String value) {
    return 'Unrecognized content “$value”';
  }

  @override
  String get shellJsonTooDeep => 'Nesting is too deep';

  @override
  String get shellJsonExtraComma => 'Extra comma';

  @override
  String get shellJsonQuotedKey => 'Keys need double quotes';

  @override
  String get shellJsonExpectedKey => 'Expected a key here';

  @override
  String get shellJsonMissingColon => 'Missing a colon after the key';

  @override
  String get shellJsonMissingComma => 'Missing a comma here';

  @override
  String shellJsonUnexpectedContent(String value) {
    return 'Unexpected “$value” here';
  }

  @override
  String get shellJsonUnterminatedString => 'Unterminated string';

  @override
  String get shellJsonBadEscape => 'Invalid string escape';

  @override
  String get shellJsonStringNewline => 'Strings can’t contain literal line breaks';

  @override
  String get shellJsonControlCharacter => 'String contains a control character';

  @override
  String get shellJsonBadNumber => 'Invalid number format';

  @override
  String shellSkillInstallPrompt(String skill) {
    return 'Install the DSH Go interface skill $skill on this host:';
  }

  @override
  String shellSkillInstallDirectory(String skill) {
    return '1. Create the target folder `\$DSH_HOME/skills/$skill/` if needed (or `~/.dsh/skills/$skill/` if DSH_HOME isn’t set).';
  }

  @override
  String get shellSkillInstallFiles =>
      '2. Write each file below at its given relative path, keeping the contents exactly as provided.';

  @override
  String get shellSkillInstallConfirm => '4. Tell me when it’s installed.';

  @override
  String shellSkillInstallFile(String path) {
    return 'File `$path`:';
  }

  @override
  String get shellFromUiJson => 'From ui.json';

  @override
  String get shellViewSource => 'View source';

  @override
  String get shellSourcePosition => 'Location';

  @override
  String get shellRestoreDefaults => 'Reset to default';

  @override
  String get shellConfigNotApplied => 'Not applied';

  @override
  String shellConfigDroppedCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count issues not applied',
      one: '1 issue not applied',
    );
    return '$_temp0';
  }

  @override
  String shellConfigAppliedCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Applied $count items',
      one: 'Applied 1 item',
    );
    return '$_temp0';
  }

  @override
  String get shellInterfaceConfig => 'UI config';

  @override
  String get shellSkillNotInstalled => 'Skill not installed';

  @override
  String get shellInstallInterfaceSkill => 'Install interface skill';

  @override
  String get shellInstallInterfaceSkillMessage => 'Once installed, just tell AI how to tweak the interface';

  @override
  String get shellNoUiJson => 'No ui.json';

  @override
  String get shellConfigUsingPrevious => 'Not applied — keeping previous config';

  @override
  String get shellConfigDroppedHeading => 'Not applied';

  @override
  String get shellConfigNotesHeading => 'Warnings';

  @override
  String get shellConfigAppliedHeading => 'Applied';

  @override
  String shellConfigValueOptions(String noun, String value, String options) {
    return 'Unsupported $noun “$value”, options: $options';
  }

  @override
  String get shellListSeparator => ', ';

  @override
  String shellSkillInstallCheck(String command) {
    return '3. Run $command after writing the files. If it runs, installation is complete (a message about ui.json not existing yet is normal).';
  }

  @override
  String get shellSemanticsSeparator => ', ';

  @override
  String shellChatsArchivedPartial(int count, int failed) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Archived $count chats',
      one: 'Archived 1 chat',
    );
    String _temp1 = intl.Intl.pluralLogic(
      failed,
      locale: localeName,
      other: 'couldn’t archive $failed chats',
      one: 'couldn’t archive 1 chat',
    );
    return '$_temp0; $_temp1';
  }

  @override
  String get shellPanelOverview => 'Info';

  @override
  String get shellPanelWorkspace => 'Workspace';

  @override
  String get shellPanelModel => 'Model';

  @override
  String get shellPanelHost => 'Host';

  @override
  String get shellPanelOpenFull => 'Open full page';

  @override
  String get shellPanelNoPlugins => 'No plugin panels for this chat yet';

  @override
  String shellPanelTokensUsed(String tokens) {
    return '$tokens tokens used';
  }

  @override
  String shellPanelMore(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count more', one: '1 more');
    return '$_temp0';
  }

  @override
  String shellPanelTodosLeft(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count more to-dos', one: '1 more to-do');
    return '$_temp0';
  }

  @override
  String get shellQuickPanel => 'Shortcuts';

  @override
  String shellQuickPanelHint(String path) {
    return 'Change these in $path';
  }

  @override
  String get autoResumeTitle => 'After the restart';

  @override
  String autoResumeWaiting(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'The host restarted with $count sessions mid-task',
      one: 'The host restarted with 1 session mid-task',
    );
    return '$_temp0';
  }

  @override
  String get autoResumeWaitingBody => 'Pick them up and DSH carries on where it stopped';

  @override
  String autoResumeMoving(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Bringing $count sessions back',
      one: 'Bringing 1 session back',
    );
    return '$_temp0';
  }

  @override
  String get autoResumeMovingBody => 'You’ll see here when they’re back';

  @override
  String get autoResumeSettled => 'Recovery after the restart is done';

  @override
  String autoResumeSettledBody(int resumed, int failed) {
    return '$resumed picked up, $failed couldn’t be recovered';
  }

  @override
  String get autoResumeAll => 'Resume all';

  @override
  String get autoResumeDetails => 'Details';

  @override
  String get autoResumeClear => 'Got it';

  @override
  String get autoResumeFailed => 'That didn’t go through. Try again';

  @override
  String get autoResumeNothing => 'Nothing to recover right now';

  @override
  String autoResumeSheetHint(int limit) {
    return 'These sessions were mid-task when the host restarted. Choose which to pick up, up to $limit at a time; the rest are let go.';
  }

  @override
  String get autoResumeSheetSettled => 'How each session came back after the restart.';

  @override
  String get autoResumeGroupWaiting => 'Waiting for you';

  @override
  String get autoResumeGroupNow => 'This time';

  @override
  String get autoResumeGroupEarlier => 'Earlier';

  @override
  String get autoResumeLetGo => 'Let them go';

  @override
  String autoResumeChosen(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'Resume $count', one: 'Resume 1');
    return '$_temp0';
  }

  @override
  String get autoResumeQueued => 'Queued';

  @override
  String get autoResumeResuming => 'Resuming';

  @override
  String get autoResumeResumed => 'Picked up';

  @override
  String get autoResumeUnflushed => 'Back, though its last output may not have been saved';

  @override
  String get autoResumeFailedItem => 'Couldn’t be recovered';

  @override
  String get autoResumeUntitled => 'Untitled session';

  @override
  String get shellUsagePrivateAndroid =>
      'This build disables DSH Pocket usage statistics, daily activity, install reports and built-in engine telemetry. Google ML Kit, used for text recognition and QR pairing, may send its own metrics to Google.';

  @override
  String get slimTitle => 'Simple mode';

  @override
  String get pocketSlimFooter =>
      'Hiding a feature keeps its data. Task notifications work without the pet. The companion room is foreground-only. The local engine applies the room switch on its next start.';

  @override
  String get slimFooter =>
      'Only what\'s on shows up; anything off leaves the drawer, Settings and the tips. Its data stays, and it comes back when you turn it on. Putting the companion room away also turns off Stay with me.';

  @override
  String slimInterfaceValue(String mode) {
    return '$mode · Simple';
  }

  @override
  String get slimPets => 'Pet';

  @override
  String get slimCompanionDetail => 'Someone to talk to who remembers you';

  @override
  String get slimTavernDetail => 'Import a character card and start a story';

  @override
  String get slimPetsDetail => 'The little pet keeping you company in chats';

  @override
  String get slimCommunityDetail => 'The forum and the groups';

  @override
  String get slimStepTitle => 'Keep it simple?';

  @override
  String get slimStepMessage =>
      'DSH Pocket does a lot. Put away what you won\'t use; change it anytime in Settings › Interface.';

  @override
  String get slimStepFull => 'Everything';

  @override
  String get slimStepFullDetail => 'Every feature stays';

  @override
  String get slimStepSlimDetail => 'Leave out what you won\'t use';

  @override
  String get slimPickTitle => 'What won\'t you use?';

  @override
  String get slimPickMessage =>
      'Ticked ones are put away with their data kept. Bring them back anytime in Settings › Interface.';

  @override
  String get slimPickConfirm => 'Put these away';

  @override
  String get speechReadAloud => 'Read aloud';

  @override
  String get speechReadAloudStop => 'Stop reading';

  @override
  String get speechReadSection => 'Read aloud';

  @override
  String get speechReadFooter => 'Used by the read-aloud key under replies, the companion room and voice calls.';

  @override
  String get speechVoiceTitle => 'Reading voice';

  @override
  String get speechVoiceHello => 'Hello, this is the reading voice.';

  @override
  String get speechVoiceDeepseek => 'DeepSeek';

  @override
  String get speechVoiceDeepseekHint =>
      'Bills your DeepSeek account first, falling back to your API key in Settings. No setup needed';

  @override
  String get speechVoiceDeepseekFooter =>
      'Billed per character read (see the DeepSeek platform for pricing). Code blocks, tables, and links are skipped.';

  @override
  String get speechVoiceStella => 'Stella (female)';

  @override
  String get speechVoiceTide => 'Tide (male)';

  @override
  String get speechVoiceStellaShort => 'Stella';

  @override
  String get speechVoiceTideShort => 'Tide';

  @override
  String get speechVoiceFollow => 'Same as read aloud';

  @override
  String get speechVoiceFollowHint => 'Uses the voice in Settings › Voice';

  @override
  String get speechNotSetUp => 'No reading voice set—check Settings › Voice';

  @override
  String get speechNoCredential => 'Sign in to DeepSeek or add an API key in Settings first';

  @override
  String get speechAccountUnusable => 'Your DeepSeek account can\'t use voice directly.\nAdd an API key in Settings.';

  @override
  String get speechSignIn =>
      'DeepSeek account can\'t use speech (sign-in expired or API key required). Sign in again or add an API key';

  @override
  String get speechUnauthorized => 'The DeepSeek API key was refused. Check it in Settings';

  @override
  String get speechBalance => 'Not enough DeepSeek balance';

  @override
  String get speechRateLimited => 'Too many requests. Try again shortly';

  @override
  String get speechNothingToRead => 'This reply has no text to read';

  @override
  String get speechNotHeard => 'Didn\'t catch that. Say it again';

  @override
  String get speechTooLong => 'That recording is too long. Try shorter parts';

  @override
  String get speechBusy => 'The speech service is busy. Try again shortly';

  @override
  String get speechNetwork => 'Can\'t reach the speech service. Check the network';

  @override
  String get speechReadFailed => 'Couldn\'t read it aloud';

  @override
  String get speechListenFailed => 'Couldn\'t recognize it';

  @override
  String get speechCloudNotice => 'Audio is sent to DeepSeek. Switch to the voice model to keep it on-device.';

  @override
  String get speechCloudNotSetUp => 'No cloud recognition service is set up';

  @override
  String get speechCallTile => 'Voice call';

  @override
  String get speechCallSection => 'Voice calls';

  @override
  String get speechCallFooter =>
      'In a call, pause after you speak and it is sent; the answer is read while it is written.';

  @override
  String get speechCallBargeIn => 'Interrupt by speaking';

  @override
  String get speechCallBargeInHint =>
      'When you speak over the AI it goes quiet; a “yeah” lets it go on, anything else stops it';

  @override
  String get speechCallSpoken => 'Spoken answers';

  @override
  String get speechCallSpokenHint => 'The call\'s first message asks for short, conversational answers';

  @override
  String get speechCallSpeaker => 'Speakerphone by default';

  @override
  String get speechCallSpeakerHint => 'Headphones always win when connected';

  @override
  String get speechCallHint =>
      '(This is a voice call; what I say comes through speech recognition. Please answer briefly and conversationally, without Markdown, lists, tables or code blocks.)';

  @override
  String speechCallCutNote(String heard) {
    return '(I cut you off at “$heard”; I didn\'t hear the rest.)';
  }

  @override
  String get speechCallCutEarly => '(I cut you off before you said anything; I didn\'t hear that answer.)';

  @override
  String get speechCallCue => 'Thinking sound';

  @override
  String get speechCallCueHint => 'A soft chime when an answer is slow to start';

  @override
  String get speechCallBackground => 'Keep call in background';

  @override
  String get speechCallBackgroundHint =>
      'Keep talking when switching apps or locking the screen; ends if turned off or restricted by the system';

  @override
  String get speechCallInHeader => 'Voice call in chat header';

  @override
  String get speechCallInHeaderHint =>
      'Only shows the voice-call entry in the chat header; does not affect voice input';

  @override
  String get speechLiveSection => 'Live captions';

  @override
  String get speechLiveName => 'Streaming recognizer';

  @override
  String get speechLiveSystemName => 'System recognizer (Mandarin)';

  @override
  String get speechLiveSystemReadyNote => 'Provided by HarmonyOS, no model to download; calls use it automatically';

  @override
  String get speechLiveSystemBusy => 'In use';

  @override
  String get speechLiveSystemBusyNote => 'Voice input or another recognition is using it; tap Retry when it is done';

  @override
  String speechLiveSystemFailedNote(String reason) {
    return 'System recognition isn\'t available on this phone now: $reason';
  }

  @override
  String get speechLiveSystemFooter =>
      'Live captions and barge-in run locally on HarmonyOS.\n\nText sent to AI still uses the recognizer above (cloud uploads audio).';

  @override
  String speechLiveAbsentNote(String mb) {
    return 'Shows words as you speak and reacts faster when you cut in. About $mb, runs locally on your phone';
  }

  @override
  String speechLiveReadyNote(String mb) {
    return 'Using $mb. Calls use it automatically';
  }

  @override
  String get speechLiveBlocked => 'Off';

  @override
  String get speechLiveBlockedNote =>
      'Live captions crashed on this phone and were turned off (calls still work). Delete and redownload to retry.';

  @override
  String get speechLiveFooter =>
      'Live captions and barge-in run on-device.\n\nText sent to AI still uses the recognizer above (cloud uploads audio).';

  @override
  String get speechLiveDeleteTitle => 'Delete the streaming recognizer?';

  @override
  String get speechLiveDeleteBody => 'Calls will stop showing live captions. You can download it again any time.';

  @override
  String get speechCallStarting => 'Connecting';

  @override
  String get speechCallListening => 'Listening';

  @override
  String get speechCallHearing => 'You\'re speaking';

  @override
  String get speechCallThinking => 'Thinking';

  @override
  String get speechCallSpeaking => 'Speaking. Tap the light to skip';

  @override
  String get speechCallMuted => 'Muted';

  @override
  String get speechCallEnded => 'Call ended';

  @override
  String get speechCallEndPermission => 'No microphone permission';

  @override
  String get speechCallEndMicrophone => 'The microphone is busy or can\'t be opened';

  @override
  String get speechCallEndNoRecognizerSignedIn =>
      'Can\'t recognize call audio: your signed-in account can\'t pay for DeepSeek speech on this connection (older DSH or via DSH Remote).\n\nAdd a DeepSeek API key in Settings, or download the voice model in Settings › Voice.';

  @override
  String get speechCallEndNoRecognizer =>
      'Calls need speech recognition: sign in to DeepSeek, add an API key, or download the voice model.';

  @override
  String get speechCallEndBackground => 'Calls end when the app goes to the background';

  @override
  String get speechCallEndFailed => 'Recording failed; the call has ended';

  @override
  String get speechCallSendFailed => 'That didn\'t go through. Say it again';

  @override
  String get speechCallSkipHint => 'Skip this answer';

  @override
  String get speechCallTranscript => 'Captions';

  @override
  String get speechCallTranscriptHint => 'Everything said on this call';

  @override
  String get speechCallTranscriptEmpty => 'Nothing said yet. What you both say is written down here, line by line.';

  @override
  String get speechCallTranscriptCut => 'You cut in here';

  @override
  String get speechCallMute => 'Mute';

  @override
  String get speechCallUnmute => 'Unmute';

  @override
  String get speechCallHangUp => 'Hang up';

  @override
  String get speechCallSpeakerOn => 'Speaker';

  @override
  String get speechCallEarpiece => 'Earpiece';

  @override
  String get speechBackdropTitle => 'Call background';

  @override
  String get speechCallSettings => 'Call settings';

  @override
  String get speechCallPause => 'Pause before she answers';

  @override
  String get speechCallPauseQuick => 'Short';

  @override
  String get speechCallPauseNormal => 'Medium';

  @override
  String get speechCallPausePatient => 'Long';

  @override
  String get speechCallPauseHint => 'Pick Long if she cuts in while you pause; Short if she feels slow to answer.';

  @override
  String get speechCallSpeechSection => 'Voice and recognition';

  @override
  String get speechCallVoice => 'Her voice';

  @override
  String get speechCallSpeechHint => 'Changes apply from the next sentence.';

  @override
  String get speechBackdropSea => 'Deep sea';

  @override
  String get speechBackdropImage => 'My picture';

  @override
  String get speechBackdropImagePick => 'Pick a picture';

  @override
  String get speechBackdropCompanion => 'Companion';

  @override
  String get speechBackdropHint =>
      'Pictures are softened and darkened so captions stay readable. With your companion, she speaks along with the voice.';

  @override
  String get speechBackdropHintChange =>
      'Tap My picture again to change it. With your companion, she speaks along with the voice.';

  @override
  String get speechBackdropNoCompanion => 'Set her up in the companion room first to bring her into calls.';

  @override
  String get speechBackdropReplace => 'Change picture';

  @override
  String get speechBackdropPickFailed => 'That picture can\'t be used. Try another';

  @override
  String get speechCallVisual => 'Light';

  @override
  String get speechCallVisualRing => 'Ring';

  @override
  String get speechCallVisualMono => 'Line';

  @override
  String get speechCallVisualGlass => 'Orb';

  @override
  String get speechInsecure => 'Service URL isn\'t HTTPS—won\'t send your key.';

  @override
  String get speechVoiceApi => 'API';

  @override
  String get speechVoiceBase => 'Address';

  @override
  String get speechVoiceBaseHelper => 'Up to /v1; the app adds /audio/speech';

  @override
  String get speechVoiceBody => 'Body';

  @override
  String get speechVoiceBodyHelper => '{text} becomes what she says';

  @override
  String get speechVoiceCustom => 'Custom HTTP';

  @override
  String get speechVoiceCustomHint => 'Anything else: describe the request and the reply';

  @override
  String get speechVoiceFemale => 'female';

  @override
  String get speechVoiceField => 'Audio field';

  @override
  String get speechVoiceFieldHelper =>
      'For JSON replies, enter the audio field path (e.g. data.audio, base64 or URL); leave blank for raw audio';

  @override
  String get speechVoiceHeaders => 'Headers';

  @override
  String get speechVoiceHeadersHelper => 'One per line; kept in secure storage';

  @override
  String get speechVoiceKeyHelper => 'Kept in this phone\'s secure storage';

  @override
  String speechVoiceKeyWhere(String site) {
    return 'Get one at $site; kept in this phone\'s secure storage';
  }

  @override
  String get speechVoiceMale => 'male';

  @override
  String get speechVoiceMethod => 'Method';

  @override
  String get speechVoiceModel => 'Model';

  @override
  String get speechVoiceNotSetUp => 'Fill in the address above first.';

  @override
  String get speechVoiceOpenai => 'OpenAI-compatible API';

  @override
  String get speechVoiceOpenaiHint =>
      'Works with OpenAI, SiliconFlow, and self-hosted GPT-SoVITS, CosyVoice, or edge-tts';

  @override
  String get speechVoicePreset => 'Popular services';

  @override
  String get speechVoicePresetHint => 'Xiaomi MiMo, OpenAI, SiliconFlow, Alibaba Model Studio: just add a key';

  @override
  String get speechVoicePresetVoice => 'Preset voice';

  @override
  String get speechVoicePreview => 'Preview';

  @override
  String speechVoicePreviewFailed(String reason) {
    return 'Didn\'t work: $reason';
  }

  @override
  String get speechVoicePreviewOk => 'It works. Did you hear her?';

  @override
  String get speechVoicePreviewing => 'Requesting…';

  @override
  String get speechVoicePrivacy => 'What she says is sent to the service you enter.';

  @override
  String get speechVoiceRequest => 'Request';

  @override
  String get speechVoiceService => 'Service';

  @override
  String get speechVoiceSource => 'Voice';

  @override
  String get speechVoiceStyle => 'Speaking style';

  @override
  String get speechVoiceStyleHelper =>
      'Describe her tone and the service reads in it; leave empty for the default gentle girl\'s voice';

  @override
  String get speechVoiceSystem => 'The phone\'s own';

  @override
  String get speechVoiceSystemHint => 'System text-to-speech, works offline';

  @override
  String get speechVoiceUnavailable => 'No Chinese voice installed. Add one under Text-to-speech in system settings.';

  @override
  String get speechVoiceUrl => 'Request URL';

  @override
  String get speechVoiceUrlHelper => '{text} works in the URL too';

  @override
  String get speechVoiceVoice => 'Voice';

  @override
  String get speechVoiceVoiceCustomHelper => 'Pick one, or type a voice ID the service gave you';

  @override
  String get speechVoiceVoiceHelper => 'The service\'s voice name, like alloy, or a speaker on your own server';

  @override
  String starPromptTitle(int hours) {
    String _temp0 = intl.Intl.pluralLogic(
      hours,
      locale: localeName,
      other: 'I’ve kept you company in DSH Pocket for $hours hours now~',
      one: 'I’ve kept you company in DSH Pocket for an hour now~',
      zero: 'I’ve kept you company in DSH Pocket for half an hour now~',
    );
    return '$_temp0';
  }

  @override
  String get starPromptBody =>
      'DSH Pocket is free and open source. If it’s made your phone a little nicer to use, please give it a Star — it means so much to this little whale!';

  @override
  String get starPromptPlea => 'Pretty please~ It really matters!!';

  @override
  String get starPromptBody2 =>
      'Looks like you like it here! A Star takes a few seconds, helps more people find DSH Pocket, and keeps this little whale going!';

  @override
  String get starPromptPlea2 => 'Just one star from you~';

  @override
  String get starPromptBody3 =>
      'DSH Pocket is free, with no ads — Stars are how more people get to see it. If it’s helped you, would you give this little whale a star?';

  @override
  String get starPromptPlea3 => 'Waiting here with hopeful eyes~';

  @override
  String get starPromptBody4 =>
      'I’ve been here all along. If DSH Pocket is something you open every day now, a Star is the best thank-you its author could get.';

  @override
  String get starPromptPlea4 => 'Pretty please, just one tap~';

  @override
  String get starPromptBody5 =>
      'This is the last time I’ll ask. Star or not, I’ll keep you company all the same. But if you’d like, a Star would make this little whale very happy!';

  @override
  String get starPromptPlea5 => 'Last time, pretty please!';

  @override
  String get starPromptStar => 'Star it on GitHub';

  @override
  String get starPromptDone => 'Already starred';

  @override
  String get starPromptLater => 'Maybe later';

  @override
  String get starSettingsTitle => 'Star DSH Pocket on GitHub';

  @override
  String get starMonthTitle => 'Support DSH Pocket';

  @override
  String get starMonthBody => 'If DSH Pocket has helped you, you can star the project on GitHub.';

  @override
  String get starMonthPlea => 'Thank you for your support.';

  @override
  String get hubStartPage => 'Start page';

  @override
  String get hubChatSuggestions => 'Chat suggestions';

  @override
  String get hubChatSuggestionsHint => 'Show chat suggestions on the start page';

  @override
  String get searchKwChatSuggestions => 'start page,empty page,new chat,chat suggestions,suggestion cards';

  @override
  String get phoneStartupFailureStopping => 'Startup failed; stopping';

  @override
  String phoneStartupFailureStoppingDetail(String reason) {
    return 'Startup failed; stopping. $reason';
  }

  @override
  String get phoneStartupTokenTimeout => 'Startup timed out (no startup token after 180 seconds). Check the logs.';

  @override
  String get phoneStartupPortNotReady =>
      'Startup token received, but the local service port isn\'t ready. Check the logs.';

  @override
  String get stateDiagnosticsSubject => 'DSH Pocket diagnostics bundle';

  @override
  String get stateStoragePermission => 'No storage permission to save to Downloads';

  @override
  String get stateDiagnosticsStorageFull => 'Not enough storage to create the diagnostics bundle';

  @override
  String get stateDiagnosticsExportFailed => 'Couldn’t export diagnostics bundle';

  @override
  String get stateForumUnreachable => 'Can’t reach the forum';

  @override
  String get stateSignInExpired => 'Sign-in expired. Sign in again.';

  @override
  String get stateForbidden => 'Permission denied';

  @override
  String get stateForumContentMissing => 'Content not found or deleted';

  @override
  String get stateTooManyActions => 'Too many actions. Try again later.';

  @override
  String get stateForumSendFailed => 'Couldn’t send';

  @override
  String get stateForumServerError => 'The forum is having trouble';

  @override
  String get stateBrowserOpenFailed => 'Couldn’t open the browser';

  @override
  String get stateSignInStartFailed => 'Couldn’t start sign-in';

  @override
  String get stateSignInIncompleteRetry => 'Sign-in didn’t finish. Try again.';

  @override
  String get statePluginLabel => 'Plugin';

  @override
  String get stateConfigLabel => 'Configuration';

  @override
  String get stateConfigShare => 'Shared configuration';

  @override
  String get stateShareCode => 'Share code';

  @override
  String get stateCopyShareCodeFirst => 'Copy a share code from Share first';

  @override
  String get stateFileOpenFailed => 'Can’t open this file';

  @override
  String get stateLinkOpenFailed => 'Can’t open this link';

  @override
  String get stateAlertPublicDone => 'A turn finished';

  @override
  String get stateAlertPublicFailed => 'A turn failed';

  @override
  String get stateAlertPublicStopped => 'A turn stopped';

  @override
  String get stateAlertPublicApproval => 'A step needs your approval';

  @override
  String get stateAlertPublicQuestion => 'A question needs your answer';

  @override
  String get stateAlertTurnDone => 'This turn finished';

  @override
  String get stateAlertOutputLimit => 'Ended · Output limit reached';

  @override
  String get stateAlertTurnBlocked => 'This turn was blocked';

  @override
  String get stateAlertEngineRestarted => 'Interrupted · Engine restarted';

  @override
  String get stateAlertMissingKey => 'Error · No API key set';

  @override
  String get stateAlertTurnFailed => 'This turn failed';

  @override
  String get stateRunCommand => 'Run command';

  @override
  String get stateWriteFile => 'Write file';

  @override
  String get stateEditFile => 'Edit file';

  @override
  String get stateOpenPage => 'Open web page';

  @override
  String get stateWebSearch => 'Web search';

  @override
  String get stateAlertQuestion => 'A question for you';

  @override
  String get stateSizeSmall => 'Small';

  @override
  String get stateSizeStandard => 'Standard';

  @override
  String get stateSizeLarge => 'Large';

  @override
  String get stateSizeCustom => 'Custom';

  @override
  String get statePetDone => 'Done';

  @override
  String get statePetFailed => 'Something went wrong';

  @override
  String get statePhoneNotReady => 'Phone control isn’t ready';

  @override
  String get stateBackgroundRestricted => 'Background network access is restricted';

  @override
  String get stateBackgroundFinish => 'Let chats finish in the background';

  @override
  String get stateDeepSeekAccount => 'DeepSeek account';

  @override
  String get stateAccountUnreachable => 'Can’t reach DeepSeek';

  @override
  String get stateAccountUnavailable => 'DeepSeek sign-in is unavailable';

  @override
  String get stateSignInIncomplete => 'Sign-in didn’t finish';

  @override
  String get stateSignInTimeout => 'Sign-in timed out';

  @override
  String get stateSignInSaveFailed => 'Couldn’t save sign-in details';

  @override
  String get stateEngineNotReady => 'The engine isn’t ready';

  @override
  String get stateSignInInterrupted => 'Sign-in interrupted';

  @override
  String get stateAccountUnsupported => 'This engine doesn’t support account sign-in';

  @override
  String get stateCheckPhoneNetwork => 'Check your phone’s network and try again';

  @override
  String get stateServiceUnavailableRetry => 'Service unavailable. Try again later.';

  @override
  String get stateAuthorizationFailed => 'Authorization failed. Sign in again.';

  @override
  String get stateAuthorizationExpired => 'Authorization page expired. Sign in again.';

  @override
  String get stateRestartEngineRetry => 'Restart from Engine, then try again';

  @override
  String get stateEngineStartingRetry => 'The engine is starting. Try again later.';

  @override
  String get stateEngineDisconnectedSignIn => 'Engine disconnected. Sign in again.';

  @override
  String get stateUpdateRuntimeOrKey => 'Update the runtime or use an API key';

  @override
  String get stateEngineDisconnected => 'Engine disconnected';

  @override
  String get stateAgentError => 'Error';

  @override
  String get stateNotRunning => 'Not running';

  @override
  String get stateAgentOneShot => 'One-shot';

  @override
  String get stateAgentContinuable => 'Continuable';

  @override
  String get stateAgentExternal => 'External task';

  @override
  String get stateSubagent => 'Subagent';

  @override
  String get stateParentChat => 'Parent chat';

  @override
  String get statePreparing => 'Provisioning';

  @override
  String get stateIconMist => 'Mist blue';

  @override
  String get stateIconNight => 'Nightfall';

  @override
  String get stateIconFrost => 'Frost white';

  @override
  String get stateIconInk => 'Ink';

  @override
  String get stateAppDisclaimer =>
      'DSH Pocket is an unofficial Root edition based on DSH Go 2.1.0 and DeepSeek Harness.\nModified 2026-12-18 · AGPL-3.0';

  @override
  String get stateWallpaper => 'Wallpaper';

  @override
  String get stateFileMissing => 'File not found. It may have been deleted or moved.';

  @override
  String get stateFileNoApp => 'No app on this phone can open this file type';

  @override
  String get stateFileConnectionLimit => 'File is too large for this connection';

  @override
  String get stateFileReadUnsupported => 'This connection can’t read files';

  @override
  String get stateArtifactImage => 'Image';

  @override
  String get stateArtifactDocument => 'Document';

  @override
  String get stateArtifactSheet => 'Spreadsheet';

  @override
  String get stateArtifactSlides => 'Presentation';

  @override
  String get stateArtifactArchive => 'Archive';

  @override
  String get stateArtifactAudio => 'Audio';

  @override
  String get stateArtifactVideo => 'Video';

  @override
  String get stateArtifactWeb => 'Web page';

  @override
  String get stateArtifactText => 'Text';

  @override
  String get stateArtifactFile => 'File';

  @override
  String get statePrivateKeyTooLarge => 'File is too large to be a private key';

  @override
  String get stateBotTeamBusy => 'Another DSH is using this team';

  @override
  String get stateBotOperationFailed => 'Couldn’t finish. Try again.';

  @override
  String get stateBotMissing => 'This host doesn’t have DS Bot';

  @override
  String get stateHostAuthFailed => 'Host authentication failed';

  @override
  String get stateUnexpectedError => 'Something went wrong';

  @override
  String get stateGroupChat => 'Group chat';

  @override
  String get stateBotNewMessage => 'New bot message';

  @override
  String get stateChatAgentBusy => 'AI is busy. Try again later.';

  @override
  String get stateChatWriterHeld => 'This chat is in use elsewhere';

  @override
  String get stateChatModelUnavailable => 'This model is unavailable';

  @override
  String get stateChatAttachmentInvalid => 'Can’t send this attachment';

  @override
  String get stateChatForkUnavailable => 'Can’t branch here';

  @override
  String get stateChatPresetBroken => 'A plugin in this preset didn’t load';

  @override
  String get stateChatPresetMissing => 'This preset can’t be found';

  @override
  String stateChatPresetGone(String preset) {
    return 'Preset “$preset” isn’t available. The plugin that provides it may have been removed or may not work with this engine version';
  }

  @override
  String get stateChatImagesTooLarge => 'Images are too large. Send fewer at once.';

  @override
  String get stateChatSyncInterrupted => 'Chat sync interrupted';

  @override
  String get stateChatSynchronizing => 'Syncing chat';

  @override
  String get stateChatSyncRetry => 'Sync again';

  @override
  String get stateChatSyncRequired => 'Chat is not synced yet. Sync again and retry.';

  @override
  String get stateChatAutoApproveFailed => 'Couldn’t allow automatically';

  @override
  String get stateCommandMissing => 'Command not found';

  @override
  String get stateCommandFailed => 'Command didn’t run';

  @override
  String get stateChatStopSteered => 'Couldn’t stop this turn. Sent as a steer.';

  @override
  String get stateChatTextOnlyModel =>
      'Sent as files (model doesn’t declare vision). Switch models or set its Input to “Text + image”.';

  @override
  String get stateAttachmentUploadFailed => 'Couldn’t upload attachment';

  @override
  String get stateChatImageModelRequired =>
      'Model doesn’t declare vision. Switch models or set its Input to “Text + image” to send.';

  @override
  String get stateSendFailed => 'Couldn’t send';

  @override
  String get stateChatStopFailed => 'Couldn’t stop. Try again.';

  @override
  String get stateChatTurnEnded =>
      'Cannot steer in this turn. Nothing was withdrawn or resent; check the latest queue.';

  @override
  String get stateChatSteerFailed => 'Couldn’t steer';

  @override
  String get stateChatUndoTooLate => 'Too late. AI has already read this message.';

  @override
  String get stateChatUndoFailed => 'Couldn’t undo';

  @override
  String get stateChatApprovalFailed => 'Couldn’t submit approval';

  @override
  String get stateChatAnswerFailed => 'Couldn’t submit answer';

  @override
  String get stateChatModelSwitchFailed => 'Couldn’t switch model';

  @override
  String get stateChatHistoryFailed => 'Couldn’t load history';

  @override
  String get stateChatBranchLastReply => 'Branch only from the last reply of a finished turn';

  @override
  String get stateChatBranchFailed => 'Couldn’t branch';

  @override
  String get stateChatEarlierHistoryFailed => 'Couldn’t load earlier history';

  @override
  String get stateChatNoEarlierHistory => 'This action needs earlier chat history, but none is available.';

  @override
  String get stateCommandNewDescription => 'Start a new chat';

  @override
  String get stateModelLabel => 'Model';

  @override
  String get stateCommandModelDescription => 'Change model and thinking depth';

  @override
  String get stateCommandExportLabel => 'Export logs';

  @override
  String get stateCommandExportDescription => 'Export this chat’s full history as a ZIP to share or save to Downloads';

  @override
  String get stateAllFeatures => 'All features';

  @override
  String get stateCommandFeaturesDescription => 'Access every feature in DSH Web';

  @override
  String get stateCompactLabel => 'Compact';

  @override
  String get stateCommandCompactDescription => 'Compact the chat above to free up context';

  @override
  String get statePermissionLabel => 'Permission';

  @override
  String get stateCommandPermissionDescription => 'Switch the permission preset (sandbox mode + approval policy)';

  @override
  String get stateCommandPermissionHint => '<preset name>';

  @override
  String get statePlanLabel => 'Plan';

  @override
  String get stateCommandPlanDescription => 'Enter or leave Plan mode';

  @override
  String get stateGoalLabel => 'Goal';

  @override
  String get stateCommandGoalDescription => 'Set or view the goal for a long-running task';

  @override
  String get stateFeedbackLabel => 'Feedback';

  @override
  String get stateCommandFeedbackDescription => 'Send feedback on this chat';

  @override
  String get stateCommandFeedbackHint => '<message>';

  @override
  String get stateShareFileTooLarge => 'A file was too large and wasn’t added';

  @override
  String get stateShareFileUnreadable => 'Couldn’t read a file';

  @override
  String get stateShareImagesOnly => 'This host can only send images';

  @override
  String get stateComposerInserted => 'Added to the composer';

  @override
  String get stateCordisPending => 'Pending';

  @override
  String get stateCordisStarting => 'Starting';

  @override
  String get stateCordisRunFailed => 'Run failed';

  @override
  String get stateCordisNoApproval => 'Run permission wasn’t granted';

  @override
  String get stateCordisBackendFailed => 'Couldn’t start the background component';

  @override
  String get stateCordisClientLoadFailed => 'Couldn’t load the interface';

  @override
  String get stateCordisRenderFailed => 'Couldn’t display the interface';

  @override
  String get stateCordisFailed => 'Couldn’t run';

  @override
  String get stateDrawerAll => 'All';

  @override
  String get stateDrawerUnread => 'Unread';

  @override
  String get stateDrawerToday => 'Today';

  @override
  String get stateDrawerThisWeek => 'This week';

  @override
  String get stateDrawerEarlier => 'Earlier';

  @override
  String get stateEngineAuthFailed => 'Engine authentication failed';

  @override
  String get stateChatMissing => 'This chat is gone';

  @override
  String get stateChatFormatUnsupported =>
      'This engine can’t read this chat’s log format. Export diagnostics to check.';

  @override
  String get stateEngineUnsupported => 'Not supported by this engine version';

  @override
  String get stateEngineServiceUnavailable => 'Engine service isn’t ready. Check logs or export diagnostics.';

  @override
  String get stateEngineOperationUnavailable => 'Engine can’t run this right now. Check the engine logs.';

  @override
  String get stateSettingsRefreshed => 'Changed elsewhere. Refreshed.';

  @override
  String get stateCredentialFromEnvironment => 'Provided by the engine’s environment; can’t edit here';

  @override
  String get stateSettingsFromFile => 'Set by configuration file';

  @override
  String get stateSettingsInteger => 'Enter a whole number';

  @override
  String get stateSettingsInvalidFormat => 'Invalid format';

  @override
  String get stateSettingsReadOnly => 'Engine settings are read-only';

  @override
  String get statePluginDisabled => 'Plugin is disabled';

  @override
  String get stateSettingsRestartRequired => 'Restart the engine to change this';

  @override
  String get stateSettingsInvalidValue => 'Invalid value';

  @override
  String get stateSettingsRejected => 'The engine didn’t accept this value';

  @override
  String get stateInventoryEnabled => 'Enabled';

  @override
  String get stateInventoryDisabled => 'Disabled';

  @override
  String get stateLoading => 'Loading';

  @override
  String get stateInventoryWaiting => 'Waiting for dependencies';

  @override
  String get stateInventoryConditional => 'Conditional';

  @override
  String get stateBundleBuiltIn => 'Built into DSH';

  @override
  String get stateBundleHeadless => 'Headless';

  @override
  String get stateConfigFile => 'Configuration file';

  @override
  String get stateGoalEmpty => 'Goal can’t be empty';

  @override
  String get stateGoalPauseFailed => 'Couldn’t pause';

  @override
  String get stateGoalResumeFailed => 'Couldn’t resume';

  @override
  String get stateGoalClearOffline => 'Couldn’t clear: Can’t reach the engine';

  @override
  String get stateGoalClearFailed => 'Couldn’t clear';

  @override
  String get stateGoalStale => 'Goal changed. Try again.';

  @override
  String get stateGoalMissing => 'Goal is gone';

  @override
  String get stateGoalChatNotReady => 'Chat isn’t ready. Try again later.';

  @override
  String get stateGoalTurnsExhausted => 'No turns left';

  @override
  String get stateGoalStateChanged => 'Goal status changed';

  @override
  String get stateSshHost => 'SSH host';

  @override
  String get stateHostBrowserFailed => 'Couldn’t open browser. Copy the sign-in link and open it manually.';

  @override
  String get stateSignInFailed => 'Couldn’t sign in';

  @override
  String get stateMarketTooLarge => 'Plugin catalog is too large. Download stopped.';

  @override
  String get stateMarketUnreachable => 'Can’t reach the plugin catalog';

  @override
  String get stateMarketInsecure => 'Couldn’t connect securely to the plugin catalog';

  @override
  String get stateMarketTimeout => 'Plugin catalog timed out';

  @override
  String get stateMarketInterrupted => 'Plugin catalog download interrupted';

  @override
  String get stateRegistryDefault => 'Default registry';

  @override
  String get stateRegistryNpm => 'Official npm registry';

  @override
  String get stateRegistryMirror => 'npmmirror mirror';

  @override
  String get statePluginIncompatible => 'This plugin doesn’t support the current DSH version.';

  @override
  String get statePluginInstallCancelled => 'Installation cancelled';

  @override
  String get statePluginNoChanges => 'Nothing was changed';

  @override
  String get statePluginIncompatibleTitle => 'Incompatible with this DSH';

  @override
  String get statePluginNetworkFailed => 'Can’t connect';

  @override
  String get statePluginSourceUnreachable => 'Can’t reach the plugin’s source website';

  @override
  String get statePluginDownloadTimeout => 'Download timed out';

  @override
  String get statePluginRegistryUnavailable => 'Registry isn’t responding';

  @override
  String get statePluginPnpmMissing => 'pnpm missing';

  @override
  String get statePluginPhonePnpmMissing => 'pnpm is missing on this phone';

  @override
  String get statePluginHostPnpmMissing => 'pnpm is missing on this host';

  @override
  String get statePluginNotFound => 'Plugin not found';

  @override
  String get statePluginPackageMissing => 'Package not found in the registry';

  @override
  String get statePluginTooNew => 'Version is too new';

  @override
  String get statePluginWaitForRelease => 'Available to install 24 hours after release';

  @override
  String get statePluginVersionMissing => 'Version not found';

  @override
  String get statePluginRegistryVersionMissing => 'This version isn’t in the registry yet';

  @override
  String get stateDeviceStorageFull => 'Not enough device storage';

  @override
  String get statePluginNoWritePermission => 'No write permission';

  @override
  String get statePluginConfigReadOnly => 'Engine configuration directory isn’t writable';

  @override
  String get statePluginIntegrityFailed => 'File verification failed';

  @override
  String get statePluginDownloadIncomplete => 'Downloaded file is incomplete';

  @override
  String get statePluginBuildScripts => 'Build scripts required';

  @override
  String get statePluginBuildApproval => 'Build scripts need approval';

  @override
  String get statePluginAlreadyInstalled => 'Already installed';

  @override
  String get statePluginUninstallFirst => 'Uninstall before switching versions';

  @override
  String get statePluginInvalid => 'Not a DSH plugin';

  @override
  String get statePluginNoEntry => 'This package has no plugin entry. Installation rolled back.';

  @override
  String get statePluginInUse => 'Plugin is in use';

  @override
  String get statePluginHasDependents => 'Other plugins depend on it';

  @override
  String get statePluginManagedElsewhere => 'Can’t change this here';

  @override
  String get statePluginEngineManaged => 'This plugin is managed by the engine';

  @override
  String get statePluginAuthorizationExpired => 'Authorization expired';

  @override
  String get statePluginBuildChanged => 'Build scripts changed. Reinstall the plugin.';

  @override
  String get statePluginInvalidAddress => 'Invalid installation URL';

  @override
  String get statePluginCatalogInvalidAddress => 'The catalog’s installation URL is invalid';

  @override
  String get statePluginOperationIncomplete => 'Operation didn’t finish';

  @override
  String get statePluginRemoteForbidden => 'This host doesn’t allow remote installation';

  @override
  String get statePluginRelayToggleOnly => 'Relay connections can only turn plugins on or off';

  @override
  String get statePluginManagementUnsupported => 'Host doesn’t support plugin management';

  @override
  String get statePluginEngineUnsupported => 'This engine doesn’t support plugin management';

  @override
  String get statePluginResultMissing => 'Couldn’t get the installation result';

  @override
  String get statePluginResultPending => 'Installation result pending';

  @override
  String get statePluginDisconnected => 'Disconnected';

  @override
  String get statePluginQueued => 'Queued';

  @override
  String get statePluginRemoving => 'Uninstalling old version';

  @override
  String get statePluginInstalling => 'Downloading and installing';

  @override
  String get statePluginApplying => 'Enabling';

  @override
  String get statePluginCancelling => 'Cancelling';

  @override
  String get statePluginInstalledRestart => 'Installed. Restart to apply.';

  @override
  String get statePluginInstallFailed => 'Couldn’t install';

  @override
  String get statePluginConnectFirst => 'Connect to install plugins';

  @override
  String get stateProviderOpenAi => 'OpenAI compatible';

  @override
  String get stateProviderAnthropic => 'Anthropic compatible';

  @override
  String get stateProviderUrlRequired => 'Enter a Base URL';

  @override
  String get stateProviderUrlInvalid => 'Enter a full URL starting with http:// or https://';

  @override
  String get stateProviderUrlSuffix => 'Remove the part after ? or #';

  @override
  String get stateProviderKeyRequired => 'Enter an API key';

  @override
  String get stateProviderKeyOnly => 'Paste only the key, without the variable name';

  @override
  String get stateProviderKeyQuotes => 'Remove the surrounding quotes';

  @override
  String get stateProviderKeyInvalid => 'Key contains invalid characters';

  @override
  String get stateProviderModelRequired => 'Enter a model ID';

  @override
  String get stateProviderModelSpaces => 'Model ID can’t contain spaces';

  @override
  String get stateProviderAlreadyAdded => 'Already added';

  @override
  String get stateProviderConflict => 'Provider changed. Go back and try again.';

  @override
  String get stateProviderUnsupported => 'This engine version doesn’t support this action';

  @override
  String get stateProviderKeyRejected => 'API key is invalid or lacks permission';

  @override
  String get stateProviderModelsMissing =>
      'Model list not found. Check the Base URL, or add models manually if unsupported.';

  @override
  String get stateProviderRateLimited => 'Too many requests. Try again later.';

  @override
  String get stateProviderResponseTooLarge => 'Response is too large';

  @override
  String get stateProviderUnreachable => 'Can’t reach this address. Check the Base URL and network.';

  @override
  String get stateProviderModelsUnreadable => 'Couldn’t read the model list. Check the Base URL.';

  @override
  String get stateProviderManualModels => 'This protocol can’t list models. Add them manually.';

  @override
  String get stateProviderConfigRejected => 'The engine rejected this configuration. Check the protocol and model.';

  @override
  String get stateProviderOffline => 'Can’t reach the engine';

  @override
  String get stateSafeStartupFailed => 'Failed to start';

  @override
  String get stateSafeCrashedEarly => 'Crashed shortly after starting';

  @override
  String get stateSafeCrashedLate => 'Crashed while running';

  @override
  String get stateSafeKilled => 'Stopped by the system';

  @override
  String get stateSafeManualEntry => 'I entered Safe mode manually';

  @override
  String get stateScheduleNotCreated => 'Chat ended without creating the automation';

  @override
  String get stateScheduleChatFailed => 'Chat failed';

  @override
  String get stateScheduleResultPending => 'Still waiting for a result';

  @override
  String get statePlanPending => 'Plan review';

  @override
  String get stateQuestionPending => 'Needs an answer';

  @override
  String get stateExportRelayUnsupported => 'Export isn’t available over Relay yet';

  @override
  String get stateExportChatMissing => 'Chat not found';

  @override
  String get stateExportFailed => 'Couldn’t export';

  @override
  String get stateSizeExtraLarge => 'Extra large';

  @override
  String get stateSubscriptionUnsupported => 'This engine doesn’t support subscription sign-in';

  @override
  String get stateSubscriptionUnreachable => 'Can’t reach the sign-in service. Check your network and try again.';

  @override
  String get stateSubscriptionSignInFailed => 'Couldn’t finish signing in. Try again.';

  @override
  String get stateSubscriptionTimeout => 'Request timed out. Check your network and try again.';

  @override
  String get stateSubscriptionDisconnected => 'Engine disconnected. Try again later.';

  @override
  String get stateTerminalLimit => 'Terminal limit reached';

  @override
  String get stateTerminalStartFailed => 'Couldn’t start terminal';

  @override
  String get stateTerminalDisabledOnHost =>
      'Remote terminal is off on this computer. Enable “Terminal” in its Remote settings and retry.';

  @override
  String get stateTileDuotone => 'Duotone';

  @override
  String get stateTileGeometric => 'Geometric';

  @override
  String get stateTileGlassy => 'Glass';

  @override
  String get stateUiNative => 'Native';

  @override
  String get stateDefaultWorkspace => 'Default workspace';

  @override
  String stateDiagnosticsSaved(String where) {
    return 'Saved to $where';
  }

  @override
  String get stateDownloadsPrefix => 'Downloads/';

  @override
  String stateSharePluginCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count plugins', one: '1 plugin');
    return '$_temp0';
  }

  @override
  String stateShareSkillCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count skills', one: '1 skill');
    return '$_temp0';
  }

  @override
  String stateShareSettingCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count settings groups',
      one: '1 settings group',
    );
    return '$_temp0';
  }

  @override
  String stateAlertCompletedReply(String reply) {
    return 'Completed · $reply';
  }

  @override
  String stateAlertErrorDetail(String detail) {
    return 'Error · $detail';
  }

  @override
  String stateAlertUseTool(String name) {
    return 'Use tool $name';
  }

  @override
  String stateAlertApprovalAction(String action) {
    return 'Needs approval: $action';
  }

  @override
  String stateAlertApprovalReason(String action, String reason) {
    return 'Needs approval: $action · $reason';
  }

  @override
  String stateAlertQuestions(String question, int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Question for you: $question ($count total)',
      one: 'Question for you: $question (1 total)',
    );
    return '$_temp0';
  }

  @override
  String stateAlertQuestionText(String question) {
    return 'Question for you: $question';
  }

  @override
  String statePetChatsDone(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count chats finished',
      one: '1 chat finished',
    );
    return '$_temp0';
  }

  @override
  String statePetChatsFailed(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count chats failed',
      one: '1 chat failed',
    );
    return '$_temp0';
  }

  @override
  String statePetChatsApproval(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count chats need approval',
      one: '1 chat needs approval',
    );
    return '$_temp0';
  }

  @override
  String statePetChatsQuestion(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count chats need your answer',
      one: '1 chat needs your answer',
    );
    return '$_temp0';
  }

  @override
  String stateAttachmentEmpty(String name) {
    return '“$name” is empty';
  }

  @override
  String stateAttachmentImageLimit(String name) {
    return 'Image “$name” exceeds 20 MB';
  }

  @override
  String stateAttachmentFileLimit(String name) {
    return 'File “$name” exceeds 200 MB';
  }

  @override
  String get stateAttachmentTotalLimit => 'Attachments exceed 400 MB in total';

  @override
  String stateBotFinished(String name) {
    return '$name finished working';
  }

  @override
  String stateBotQuestion(String name, String text) {
    return '$name asks: $text';
  }

  @override
  String stateBotApproval(String name, String text) {
    return '$name needs approval: $text';
  }

  @override
  String get stateCommandPlanHint => '[off | request]';

  @override
  String get stateCommandGoalHint => '[goal | clear | pause | resume]';

  @override
  String stateShareReadFailed(String name) {
    return 'Couldn’t read “$name”';
  }

  @override
  String stateShareAttachmentLimit(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Up to $count attachments per message',
      one: 'Up to 1 attachment per message',
    );
    return '$_temp0';
  }

  @override
  String stateShareNamedFileTooLarge(String name) {
    return '“$name” is too large and wasn’t added';
  }

  @override
  String stateShareTextTruncated(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Text is too long. Kept the first $count characters.',
      one: 'Text is too long. Kept the first character.',
    );
    return '$_temp0';
  }

  @override
  String stateSettingsMinimum(String bound) {
    return 'Must be at least $bound';
  }

  @override
  String stateSettingsMaximum(String bound) {
    return 'Must be at most $bound';
  }

  @override
  String stateSettingsMultiple(String bound) {
    return 'Must be a multiple of $bound';
  }

  @override
  String stateSettingsMinLength(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'At least $count characters',
      one: 'At least 1 character',
    );
    return '$_temp0';
  }

  @override
  String stateSettingsMaxLength(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'At most $count characters',
      one: 'At most 1 character',
    );
    return '$_temp0';
  }

  @override
  String stateEngineHttpRejected(int status) {
    return 'The engine rejected the request ($status)';
  }

  @override
  String stateGoalActionOffline(String action) {
    return '$action: Can’t reach the engine';
  }

  @override
  String stateHostRemoteLabel(String name) {
    return '$name · Remote';
  }

  @override
  String stateMarketHttpError(int status) {
    return 'Can’t open the plugin catalog (HTTP $status)';
  }

  @override
  String statePluginRuntimeIncompatible(String version) {
    return 'This plugin doesn’t support the current DSH version ($version).';
  }

  @override
  String statePluginRequiredVersion(String wanted, String current) {
    return 'This plugin requires DSH $wanted. Current version: $current.';
  }

  @override
  String get statePluginRegistryUnreachable => 'Can’t reach the registry';

  @override
  String statePluginNamedRegistryUnreachable(String registry) {
    return 'Can’t reach the registry ($registry)';
  }

  @override
  String statePluginBuildsPending(String builds) {
    return 'Needs approval: $builds';
  }

  @override
  String statePluginRegistryProgress(String registry, int attempt, int attempts) {
    return 'Downloading from $registry (registry $attempt/$attempts)';
  }

  @override
  String stateProviderServiceUnavailable(int status) {
    return 'Service unavailable ($status)';
  }

  @override
  String stateProviderServiceStatus(int status) {
    return 'Service returned $status';
  }

  @override
  String stateProviderKeySaveFailed(String reason) {
    return 'Provider saved, but the key wasn’t: $reason';
  }

  @override
  String stateSafeSuspectPlugins(String what, String plugins) {
    return '$what, suspected plugins: $plugins';
  }

  @override
  String stateSafePreflightFailed(String what, String checks) {
    return '$what, startup checks failed: $checks';
  }

  @override
  String get stateListSeparator => ', ';

  @override
  String stateSafeRepairPrompt(String what) {
    return 'My DSH has a problem in normal mode ($what). Follow the Safe mode instructions to find the cause. Fix the web configuration using reversible changes, verify startup with dsh-app-plugins trial, then tell me what changed.';
  }

  @override
  String stateScheduleCreatePrompt(String title, String rule, String args) {
    return 'Create automation “$title”: $rule.\nCall schedule_create exactly once, using these arguments unchanged. Don’t run the task now.\n\n```json\n$args\n```';
  }

  @override
  String stateActionReason(String action, String reason) {
    return '$action: $reason';
  }

  @override
  String stateAlertPreviewRun(String value) {
    return 'Run: $value';
  }

  @override
  String stateAlertPreviewWrite(String value) {
    return 'Write: $value';
  }

  @override
  String stateAlertPreviewEdit(String value) {
    return 'Edit: $value';
  }

  @override
  String stateAlertPreviewOpen(String value) {
    return 'Open: $value';
  }

  @override
  String stateAlertPreviewUse(String value) {
    return 'Use tool: $value';
  }

  @override
  String get stateUiWeb => 'Web';

  @override
  String statePluginRegistryProgressUnknown(String registry, int attempt) {
    return 'Downloading from $registry (registry $attempt)';
  }

  @override
  String get stateProviderTokenCountInvalid => 'Enter a number, like 128K';

  @override
  String get appSlogan => 'Pick up your chat anywhere.';

  @override
  String get statePasteEmpty => 'No text on the clipboard to paste';

  @override
  String get statePasteDenied => 'Paste wasn’t allowed. Tap Paste again.';

  @override
  String get statePasteBusy => 'The paste prompt is still closing. Finish or cancel it, then retry.';

  @override
  String get statePasteFailed => 'Couldn’t read clipboard. Retry or type it in.';

  @override
  String get stateProviderHeaderDiscoveryUnsupported =>
      'This engine can only discover models with saved headers. Enter a model ID manually and save the provider to apply your header changes.';

  @override
  String get chatAllowSubagentMessages => 'Allow messages to this subagent';

  @override
  String get chatSubagentFileUnsupported =>
      'This subagent accepts text and images. To share a file, put it in the workspace and send its path.';

  @override
  String get systemActionsTitle => 'System actions';

  @override
  String get systemActionsSubtitle => 'Let the AI open apps and system pages for you. Turn it off anytime';

  @override
  String get systemActionsReady => 'On';

  @override
  String get systemActionsWaitingEngine => 'On, waiting for the local engine';

  @override
  String get systemActionsOffScreen => 'On, works once you\'re back in DSH Pocket';

  @override
  String get systemActionsConnecting => 'Connecting';

  @override
  String get systemActionsUnavailable => 'On, can\'t connect right now, retrying';

  @override
  String get systemActionsUnsupported => 'Not available in this version';

  @override
  String get systemActionsToggleFailed => 'Couldn\'t save. Try again';

  @override
  String get systemActionsRemoteTitle => 'You\'re connected to a remote host';

  @override
  String get systemActionsRemoteHint => 'System actions only work in the local engine\'s chats';

  @override
  String get systemActionsOnScreenTitle => 'Only works with DSH Pocket on screen';

  @override
  String get systemActionsOnScreenBody =>
      'The system blocks background apps from running these. After opening another app, the AI pauses until you return to DSH Pocket.';

  @override
  String get systemActionsCanTitle => 'What it can do';

  @override
  String get systemActionsCanOpen => 'Open an app or link';

  @override
  String get systemActionsCanOpenHint => 'Apps by package name, not by display name';

  @override
  String get systemActionsCanPages => 'Calendar, dialer, share, navigation';

  @override
  String get systemActionsCanPagesHint => 'Opens the system page; the last step is yours';

  @override
  String get systemActionsCanSettings => 'Some system settings pages';

  @override
  String get systemActionsCanSettingsHint => 'Mobile network, display, sound, NFC and this app\'s notifications';

  @override
  String get systemActionsCanNotify => 'Send a notification';

  @override
  String get systemActionsCanNotifyHint => 'Sending it doesn\'t mean you\'ve seen it';

  @override
  String get systemActionsCanClipboard => 'Write the clipboard';

  @override
  String get systemActionsCanClipboardHint => 'Write only, never read';

  @override
  String get systemActionsCanHandoff => 'Hand back to you';

  @override
  String get systemActionsCanHandoffHint => 'You handle sign-in or codes, then tap “Continue”';

  @override
  String get systemActionsCannotTitle => 'What it can\'t do';

  @override
  String get systemActionsCannotScreen => 'See the screen or tap inside other apps';

  @override
  String get systemActionsCannotScreenHint => 'The system doesn\'t allow it';

  @override
  String get systemActionsCannotOther => 'Read the clipboard, find apps by name, SMS';

  @override
  String get systemActionsCannotOtherHint => 'No reliable system API; the AI will report it as unsupported';

  @override
  String get systemActionsConfirmTitle => 'Confirmation';

  @override
  String get systemActionsConfirmValue => 'Follows permissions';

  @override
  String get systemActionsConfirmHint =>
      'Follows chat permissions: asks each time by default, skipped under Full access';

  @override
  String get systemActionsPermissionNote =>
      'System actions use these permissions too: skipped under Full access, otherwise asks each time.';

  @override
  String get systemActionsLogHint => 'Records what ran and how it ended, not the content';

  @override
  String get systemActionsLogEmptyHint => 'System actions the AI uses are listed here';

  @override
  String get systemActionsOpenedUi => 'Page opened';

  @override
  String get systemActionsResultUnknown => 'Outcome unknown';

  @override
  String get systemActionsNotSupported => 'Not supported';

  @override
  String get systemActionsNotRun => 'Didn\'t run';

  @override
  String get systemActionsDisclosureTitle => 'Before turning on system actions';

  @override
  String get systemActionsDisclosureIntro =>
      'Once on, the AI can open apps and system pages from chat. Here’s what to know:';

  @override
  String get systemActionsDisclosureWhatTitle => 'What it does';

  @override
  String get systemActionsDisclosureWhatBody =>
      'Opens apps, links, and calendar, dialer, share, or navigation pages; sends notifications, writes the clipboard, and hands steps back to you.\n\nIf system reminders are enabled in this version, it can also set alarms and timers.';

  @override
  String get systemActionsDisclosureWhenTitle => 'When';

  @override
  String get systemActionsDisclosureWhenBody =>
      'Only when needed in chat while DSH Pocket is on screen. Asks each time by default, except in Full access chats.';

  @override
  String get systemActionsDisclosureWhoTitle => 'Who gets what';

  @override
  String get systemActionsDisclosureWhoBody => 'Action outcomes return to the chat and go to your selected model.';

  @override
  String get systemActionsDisclosureNeverTitle => 'What it never does';

  @override
  String get systemActionsDisclosureNeverBody =>
      'Never reads your screen or clipboard, or taps other apps. You always confirm the final step for calls, shares, and calendar events.';

  @override
  String get systemActionsDisclosureStopTitle => 'How to stop';

  @override
  String get systemActionsDisclosureStopBody => 'Turn it off here anytime, or tap “Stop” on any hand-back prompt.';

  @override
  String get systemActionsHandoffTitle => 'Your turn';

  @override
  String get systemActionsHandoffNote =>
      'Return to DSH Pocket and tap “Continue” when done. This only confirms you’re ready—the AI can’t see what happened in other apps.';

  @override
  String get systemActionsHandoffFailed => 'That didn’t go through. Tap again if the prompt is still visible.';

  @override
  String get systemActionsResultOpened => 'Page opened; couldn’t verify whether the action was completed there.';

  @override
  String get systemActionsResultContinued =>
      'You tapped “Continue”—this only records your confirmation, not completion in another app.';

  @override
  String get systemActionsResultNotified => 'The notification was sent. Whether you saw it isn\'t known.';

  @override
  String get systemActionsResultReminder =>
      'Handed to system reminders—the system will trigger it without starting the engine.';

  @override
  String get systemActionsResultClipboard => 'The text is on the clipboard.';

  @override
  String get systemActionsResultUnknownDetail =>
      'The system call may have run with an unknown result. It won’t auto-retry—please check the actual state.';

  @override
  String get systemActionsResultUnsupported => 'HarmonyOS doesn\'t support this action. Nothing ran.';

  @override
  String get systemActionsResultOffScreen => 'DSH Pocket wasn\'t on screen. Nothing ran.';

  @override
  String get systemActionsResultUnavailable =>
      'System actions are off or unreachable, so nothing ran. Check Settings → System actions.';

  @override
  String get systemActionsResultStopped => 'Stopped.';

  @override
  String get systemActionsResultTimeout => 'Timed out with no outcome.';

  @override
  String get systemActionsResultNotRun => 'Nothing ran.';

  @override
  String get catalogSystemActions => 'System actions';

  @override
  String get catalogSystemActionsSummary => 'Open apps and system pages';

  @override
  String get searchKwSystemActions =>
      'phone control,control phone,open app,open link,calendar,dialer,share,navigation,notification,clipboard,hand back,alarm,timer';

  @override
  String get teamToolFork => 'Fork subagent';

  @override
  String get teamToolList => 'List agents';

  @override
  String get teamToolWait => 'Wait for agent input';

  @override
  String get teamToolCreate => 'Create team task';

  @override
  String get teamToolBoard => 'List team tasks';

  @override
  String get teamToolGet => 'Read team task';

  @override
  String get teamToolUpdate => 'Update team task';

  @override
  String get teamToolTimedOut => 'Wait timed out';

  @override
  String get teamToolPendingInput => 'New input available';

  @override
  String teamToolCapacity(int running, int limit) {
    return 'Running $running / $limit';
  }

  @override
  String teamToolCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tasks', one: '1 task');
    return '$_temp0';
  }

  @override
  String teamToolCursor(int cursor) {
    return 'Next page at $cursor';
  }

  @override
  String get teamToolNext => 'Offset';

  @override
  String get teamToolSize => 'Page size';

  @override
  String get teamToolRevision => 'Revision';

  @override
  String get teamToolTarget => 'Target agent';

  @override
  String get teamToolWindow => 'Wait timeout';

  @override
  String get teamToolPrompt => 'Instructions';

  @override
  String get teamToolName => 'Agent name';

  @override
  String get teamToolTaskAction => 'Action';

  @override
  String get teamToolClaim => 'Claim';

  @override
  String get teamToolRelease => 'Release';

  @override
  String get teamToolEdit => 'Edit';

  @override
  String get teamToolDependencies => 'Set dependencies';

  @override
  String get teamToolComplete => 'Complete';

  @override
  String get teamToolReopen => 'Reopen';

  @override
  String get teamToolReassign => 'Reassign';

  @override
  String get teamToolDelete => 'Delete';

  @override
  String get teamToolDeleted => 'Deleted';

  @override
  String get teamToolCorrupt => 'Child index corrupt';

  @override
  String get teamToolUnsupported => 'Unsupported child index';

  @override
  String get teamToolUnavailable => 'Child index unavailable';

  @override
  String get teamToolReady => 'Ready';

  @override
  String get teamToolBlocked => 'Not ready';

  @override
  String get teamToolOwned => 'Assigned';

  @override
  String get timelineNoTrees => 'No task trees in this conversation yet';

  @override
  String get timelineNoTasks => 'No tasks in this tree yet';

  @override
  String get timelineRetired => 'Retired';

  @override
  String get timelineProgress => 'Progress';

  @override
  String get timelineUncertainties => 'Open questions';

  @override
  String get timelineUserActions => 'Needs your input';

  @override
  String get recoveryFailed => 'Recovery failed';

  @override
  String get recoveryTurnContinued => 'The engine resumed the interrupted task';

  @override
  String get timelineChooseTree => 'Select task tree';

  @override
  String get timelineUpdateTasks => 'Update tasks';

  @override
  String get timelineNextWork => 'Next tasks';

  @override
  String get timelineReadPlan => 'Read timeline';

  @override
  String get timelineReply => 'Reply to discussion';

  @override
  String get timelineDiscussionResolved => 'Discussion resolved';

  @override
  String get timelineDiscussionReplied => 'Discussion answered';

  @override
  String get timelineUnconfirmed => 'Plan state unconfirmed';

  @override
  String get timelineConfirmed => 'Applied';

  @override
  String get timelineUnavailableControl => 'Target unavailable';

  @override
  String get timelineSuperseded => 'Superseded';

  @override
  String get timelineNextBlocked => 'Review blocked tasks';

  @override
  String timelineTaskParent(String name) {
    return 'Parent task $name';
  }

  @override
  String get timelineRootTask => 'Top-level task';

  @override
  String timelineTaskWeight(num value) {
    return 'Weight $value';
  }

  @override
  String timelinePriorityLabel(String priority) {
    return 'Priority $priority';
  }

  @override
  String get timelineIncludeDescendants => 'Include all descendants';

  @override
  String get timelineOtherTrees => 'Other task trees';

  @override
  String get timelineTaskCounts => 'Task counts by status';

  @override
  String timelineQueryLimit(int limit) {
    return 'Read up to $limit tasks';
  }

  @override
  String get timelineQueryUnfinished => 'Unfinished tasks';

  @override
  String get timelineStartTree => 'Start a task tree';

  @override
  String get timelineTaskReceipt => 'Task change receipt';

  @override
  String timelineChangedTasks(int count) {
    return 'Changed tasks: $count';
  }

  @override
  String timelineOpenDiscussions(int count) {
    return 'Open discussions: $count';
  }

  @override
  String get timelineControlPause => 'Pause requested';

  @override
  String get timelineControlResume => 'Resume requested';

  @override
  String get timelineDeliverySending => 'Sending request';

  @override
  String get timelineDeliveryAccepted => 'Host accepted the request';

  @override
  String get timelineDeliveryUnknown => 'Delivery unconfirmed';

  @override
  String get updateCheck => 'Check for updates';

  @override
  String get updateAutoCheck => 'Check automatically';

  @override
  String get updateAutoCheckDaily => 'Once a day';

  @override
  String get updateTileDownloading => 'Downloading';

  @override
  String updateTileDownloadingPercent(int percent) {
    return 'Downloading $percent%';
  }

  @override
  String get updateTileVerifying => 'Verifying';

  @override
  String get updateTileReady => 'Ready to install';

  @override
  String get updateTileInstalling => 'Installing';

  @override
  String updateTileSkipped(String version) {
    return 'Skipped $version';
  }

  @override
  String updateTileNewVersion(String version) {
    return 'New: $version';
  }

  @override
  String get updateTileUpToDate => 'Up to date';

  @override
  String get updateTileUnavailable => 'Can’t check right now';

  @override
  String get updateRateLimitedShort => 'GitHub rate-limited';

  @override
  String get updateUpToDate => 'You’re up to date';

  @override
  String get updateCheckUnavailable => 'Can’t check for updates right now. Try again later.';

  @override
  String get updateRateLimited => 'GitHub request limit reached. Try again later.';

  @override
  String get updateDownloadInterrupted => 'Download interrupted';

  @override
  String get updateDownloadInterruptedMessage => 'The network is disconnected or too slow. Retry to resume.';

  @override
  String get updateDownloadUnavailable => 'Download link unavailable';

  @override
  String get updateDownloadUnavailableMessage => 'Try again later, or download from the release page.';

  @override
  String get updateChecksumFailed => 'Package verification failed';

  @override
  String get updateChecksumFailedMessage => 'The file doesn’t match the release and was deleted. Try again.';

  @override
  String get updateChecksumMissing => 'Verification info missing';

  @override
  String get updateChecksumMissingMessage => 'For safety, download from the release page to install.';

  @override
  String get updateStorageWriteFailed => 'Couldn’t save package';

  @override
  String get updateStorageWriteFailedMessage => 'Storage may be full. Free up space and try again.';

  @override
  String get updateFreeSpaceRetry => 'Free up space and try again.';

  @override
  String updateSpaceRequired(String size) {
    return 'About $size of free space needed. Free up space and try again.';
  }

  @override
  String get updateSettingsOpenFailed => 'Couldn’t open system settings';

  @override
  String get updateSettingsOpenFailedMessage =>
      'Allow “Install unknown apps” in Settings → Apps → DSH Pocket, then return to install.';

  @override
  String get updateInstallCancelled => 'Installation cancelled';

  @override
  String get updateInstallCancelledMessage => 'The package is saved. You can install it anytime.';

  @override
  String get updateInstallUnconfirmed => 'Installation result not confirmed';

  @override
  String get updateInstallUnconfirmedMessage =>
      'The package is saved. Check any system prompts, then retry or open it with the system installer.';

  @override
  String get updateSignatureMismatch => 'App signatures don’t match';

  @override
  String get updateSignatureMismatchMessage =>
      'The installed version has a different signature (likely a test build), so uninstall it before installing this update.\n\nNote: uninstalling erases chats, Linux, and settings.';

  @override
  String get updateWrongPackage => 'Choose a DSH Pocket APK';

  @override
  String get updateWrongPackageMessage => 'The wrong file was downloaded and deleted. Try again later.';

  @override
  String get updateDowngradeBlocked => 'Can’t install an older version';

  @override
  String get updateDowngradeBlockedMessage => 'A newer version of DSH Pocket is already installed.';

  @override
  String get updateIncompatible => 'Incompatible with this phone';

  @override
  String get updateIncompatibleMessage =>
      'The package’s required Android version or processor architecture doesn’t match your phone.';

  @override
  String get updatePackageCorrupt => 'Package is damaged';

  @override
  String get updatePackageCorruptMessage => 'It was deleted. Download it again.';

  @override
  String get updateInstallBlocked => 'Installation blocked';

  @override
  String get updateInstallBlockedMessage =>
      'Allow installation in the system prompt. If blocked outright (e.g., Xiaomi), try Shizuku or on-device ADB under “Installation route”—no re-signing needed.';

  @override
  String get updateInstallIncomplete => 'Installation incomplete';

  @override
  String get updateInstallIncompleteMessage => 'Try again, or download from the release page.';

  @override
  String updateBrowserOpenFailed(String host, String path) {
    return 'Couldn’t open your browser. Visit $host$path manually.';
  }

  @override
  String updateUpToDateVersion(String version) {
    return 'You’re up to date: $version';
  }

  @override
  String updateCurrentVersion(String version) {
    return 'Current $version';
  }

  @override
  String get updateNewVersionFound => 'New version available';

  @override
  String get updateReleaseNotes => 'What’s new';

  @override
  String get updateNoReleaseNotes => 'No release notes for this version.';

  @override
  String get updateInstallKeepsData => 'DSH Pocket closes to install. Your chats and settings stay.';

  @override
  String get updateNoCompatiblePackage => 'No package for this phone';

  @override
  String get updateDownloading => 'Downloading';

  @override
  String updateDownloadSource(String source) {
    return 'Via $source';
  }

  @override
  String get updateDownloadInBackgroundNote => 'Download continues after you close this window';

  @override
  String get updateVerifyingPackage => 'Verifying package…';

  @override
  String get updateVerifyingPackageNote => 'Checking the file matches the release';

  @override
  String get updateInstalling => 'Installing…';

  @override
  String get updateConfirmInstallNote => 'Confirm installation in the system prompt';

  @override
  String get updatePackageDownloaded => 'Package downloaded';

  @override
  String get updateReadyToInstall => 'Verified and ready to install.';

  @override
  String get updateAllowInstall => 'Allow DSH Pocket to install apps';

  @override
  String get updateAllowInstallMessage =>
      'Turn on “Install unknown apps” in system settings. Installation resumes when you return.';

  @override
  String get updateOpenReleasePage => 'Open release page';

  @override
  String get updateUpdateNow => 'Update now';

  @override
  String get updateSkipVersion => 'Skip this version';

  @override
  String get updateInstallWithSystem => 'Install with the system installer';

  @override
  String get updateSystemInstallerFailed => 'Couldn\'t open the system installer';

  @override
  String get updateExportApk => 'Save the package';

  @override
  String get updateExportApkTitle => 'Save the package?';

  @override
  String get updateExportApkMessage =>
      'Copies the verified package to Downloads/DSH-Go so you can re-sign and install it (e.g., with MT Manager).\n\nNote: self-signed builds won\'t match our official signature, so future in-app updates will always fail with a signature mismatch and need manual re-signing.\n\nIf the system just blocks installs (e.g., Xiaomi), try Shizuku or on-device ADB under “Installation route” first—no re-signing needed.';

  @override
  String updateExportApkDone(String path) {
    return 'Saved to Downloads/$path';
  }

  @override
  String get updateExportApkFailed => 'Couldn\'t save the package';

  @override
  String get updateStarProject => 'Star it';

  @override
  String get updateCancelDownload => 'Cancel download';

  @override
  String get updateDownloadInBackground => 'Download in background';

  @override
  String get updateVerifying => 'Verifying…';

  @override
  String get updateInstallingBusy => 'Installing…';

  @override
  String get updateOpenPermissionSettings => 'Turn on';

  @override
  String updateNoAbiPackage(String abi) {
    return 'No $abi package for this release yet. Check the release page.';
  }

  @override
  String get updateNoPackage => 'No package for this release yet. Check the release page.';

  @override
  String updateDownloadingPercent(int percent) {
    return 'Downloading $percent%';
  }

  @override
  String get privateUpdateAccess => 'Private update access';

  @override
  String get privateUpdateHelp =>
      'Create a fine-grained GitHub token for the repository above with read-only Contents access. It is encrypted on this device. Saving checks for updates immediately.';

  @override
  String get privateUpdateToken => 'Read-only token';

  @override
  String get privateUpdateTokenInvalid => 'Paste only the token, without spaces or other text.';

  @override
  String get privateUpdateSet => 'Access saved. Tap to replace or remove.';

  @override
  String get privateUpdateMissing => 'Set up read access before checking for updates.';

  @override
  String get privateUpdateDenied =>
      'Check that your token is valid, has read access and the repository has a published release.';

  @override
  String get privateUpdateReadError => 'Could not read update access. Try again.';

  @override
  String get usageStatsTitle => 'Send anonymous usage stats';

  @override
  String get usageStatsSection => 'Improve DSH Pocket';

  @override
  String get usageStatsFooter =>
      'Covers only dsh-go feature counts, token usage, and device/version info—no chats, cards, files, or accounts. Does not control Google ML Kit SDK.';

  @override
  String get usageNoticeBody => 'No chats or personal info.\nTurn off anytime.';

  @override
  String get usageUpgradeNotice => 'New: anonymous usage stats to help improve DSH Pocket.\nNo chats or personal info.';

  @override
  String get usageV4Welcome => 'Daily feature and token summaries. No chats. Turn off anytime.';

  @override
  String get usageV4Notice => 'Daily summaries of feature usage, token counts, and crashes. No chats.';

  @override
  String get usageUpgradeLearn => 'Learn more';

  @override
  String get usageUpgradeOff => 'Turn off';

  @override
  String get usageStatsAndroidFooter =>
      'Sends anonymous feature stats (no chats, files, or accounts). When off, Android collects daily active counts only.';

  @override
  String viewArtifactSaved(String value) {
    return 'Saved to $value';
  }

  @override
  String get viewDownloadFolder => 'Downloads/';

  @override
  String get viewArtifactNoPreview => 'Can’t preview';

  @override
  String get viewArtifactNotText => 'Not a text file';

  @override
  String get viewArtifactLarge => 'Large file';

  @override
  String get viewArtifactMissing => 'This file is no longer available';

  @override
  String get viewArtifactNotFile => 'This isn’t a file';

  @override
  String get viewArtifactOpenFailed => 'Couldn’t open';

  @override
  String get viewArtifactMore => 'More actions';

  @override
  String get viewWorkspace => 'Workspace';

  @override
  String get viewArtifactEmpty => 'Empty file';

  @override
  String viewArtifactLines(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count lines', one: '1 line');
    return 'Large file. Showing the first $_temp0';
  }

  @override
  String viewArtifactRows(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count rows', one: '1 row');
    return 'Showing the first $_temp0';
  }

  @override
  String get viewArtifactColumns => 'Showing the first 200 columns';

  @override
  String viewArtifactWorksheet(int value) {
    return 'Sheet $value';
  }

  @override
  String get viewArtifactEmptySheet => 'Empty sheet';

  @override
  String get viewArtifactEmptyTable => 'Empty table';

  @override
  String get viewArtifactConvertFailed => 'Couldn’t convert';

  @override
  String get viewArtifactConverting => 'Converting to PDF…';

  @override
  String get viewArtifactImageFailed => 'Can’t display this image';

  @override
  String get viewArtifactPhoneOpen => 'Open in an app on this phone';

  @override
  String get viewArtifactPdfFailed => 'Can’t open this PDF. Try another app.';

  @override
  String viewArtifactPages(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count pages', one: '1 page');
    return '$_temp0';
  }

  @override
  String viewArtifactPage(int value) {
    return 'Page $value';
  }

  @override
  String get viewBalanceInvalidKey => 'Invalid key. Can’t check balance.';

  @override
  String get viewBalancePrefix => 'Balance ';

  @override
  String get viewBalanceLowSuffix => ' · Low balance';

  @override
  String get viewBalanceUnavailableSuffix => ' · Calls unavailable';

  @override
  String get viewBalanceTopUp => 'Top up';

  @override
  String get viewBalanceTitle => 'DeepSeek balance';

  @override
  String get viewBalanceKeyRequired => 'Enter an API key to check your balance';

  @override
  String get viewBalanceKeyInvalid => 'Invalid API key. Can’t check balance.';

  @override
  String viewBalancePaid(String value) {
    return 'Paid $value';
  }

  @override
  String viewBalanceGranted(String value) {
    return 'Bonus $value';
  }

  @override
  String get viewBalanceLow => 'Low balance';

  @override
  String get viewBalanceUnavailable => 'Calls unavailable';

  @override
  String get viewBalanceChecking => 'Checking balance…';

  @override
  String get viewBalanceCheckFailed => 'Can’t check balance right now';

  @override
  String get viewBalanceNoAlert => 'Off';

  @override
  String get viewBalanceBannerHidden => 'Balance alert hidden until next launch';

  @override
  String get viewBalanceTurnOff => 'Turn off';

  @override
  String viewBalanceBelow(String value) {
    return 'Below $value';
  }

  @override
  String get viewBalanceAlert => 'Low balance alert';

  @override
  String get viewBalanceThreshold => 'Alert threshold';

  @override
  String get viewBalanceGoTopUp => 'Top up';

  @override
  String viewBalanceRemaining(String value) {
    return 'Only $value left';
  }

  @override
  String get viewBalanceModelDisabled => 'Insufficient balance. Model disabled.';

  @override
  String get viewBalanceRestore => 'Top up to resume';

  @override
  String get viewUiIncomplete => 'View is still generating';

  @override
  String get viewUiInvalid => 'This view has a formatting error';

  @override
  String get viewUiResend => 'Ask to resend';

  @override
  String viewChartUnit(String value) {
    return 'Unit: $value';
  }

  @override
  String viewChartSeries(int value) {
    return 'Series $value';
  }

  @override
  String get viewChartTotal => 'Total';

  @override
  String get viewChartBar => 'Bar chart';

  @override
  String get viewChartHorizontalBar => 'Horizontal bar chart';

  @override
  String get viewChartLine => 'Line chart';

  @override
  String get viewChartDonut => 'Donut chart';

  @override
  String viewUiResendMessage(Object value) {
    return 'The previous dsh-ui view couldn’t be displayed: $value. Fix it and resend.';
  }

  @override
  String viewUiBytesLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first bytes', one: '1 byte');
    String _temp1 = intl.Intl.pluralLogic(second, locale: localeName, other: '$second bytes', one: '1 byte');
    return 'View is $_temp0, exceeding the limit of $_temp1';
  }

  @override
  String get viewUiEmptyCode => 'Code block is empty';

  @override
  String viewUiInvalidJson(String message) {
    return 'Invalid JSON ($message)';
  }

  @override
  String get viewUiJsonRepaired => 'Comments or trailing commas ignored';

  @override
  String get viewUiExpectedObject => 'Expected a component object';

  @override
  String viewUiDepthLimit(int first, int second) {
    return 'Depth $first exceeds the limit of $second';
  }

  @override
  String get viewUiMissingType => 'Missing type';

  @override
  String viewUiUnknownComponent(String value) {
    return 'Unknown component $value';
  }

  @override
  String viewUiAvailableTypes(String first, String second) {
    return '$first; available: $second';
  }

  @override
  String viewUiExpectedChildren(int limit) {
    return 'Expected an array of 1 to $limit components';
  }

  @override
  String viewUiHiddenItems(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count more items hidden',
      one: '1 more item hidden',
    );
    return 'Truncated: $_temp0';
  }

  @override
  String viewUiNodeLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first components', one: '1 component');
    String _temp1 = intl.Intl.pluralLogic(
      second,
      locale: localeName,
      other: '$second items truncated',
      one: '1 item truncated',
    );
    return 'Exceeded $_temp0; last $_temp1';
  }

  @override
  String viewUiChildLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first items', one: '1 item');
    String _temp1 = intl.Intl.pluralLogic(
      second,
      locale: localeName,
      other: '$second items truncated',
      one: '1 item truncated',
    );
    return 'Exceeded $_temp0; last $_temp1';
  }

  @override
  String get viewUiExpectedString => 'Expected a string';

  @override
  String viewUiTextLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first characters', one: '1 character');
    return '$_temp0, exceeding the limit of $second';
  }

  @override
  String get viewUiTextTruncated => 'Truncated: text too long';

  @override
  String get viewUiExpectedFinite => 'Expected a finite number';

  @override
  String get viewUiYes => 'Yes';

  @override
  String get viewUiNo => 'No';

  @override
  String get viewUiExpectedStringNumber => 'Expected a string or number';

  @override
  String viewUiUnknownTone(String value) {
    return 'Unknown tone $value, ignored; available: good, warn, bad';
  }

  @override
  String viewUiUnknownChart(String value) {
    return 'Unknown chart $value, drawn as bars; available: bar, hbar, line, donut';
  }

  @override
  String get viewUiExpectedCategories => 'Expected a non-empty array of labels';

  @override
  String viewUiCategoryLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first categories', one: '1 category');
    return '$_temp0, exceeding the limit of $second';
  }

  @override
  String viewUiFirstPoints(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit points', one: '1 point');
    return 'Showing only the first $_temp0';
  }

  @override
  String viewUiExpectedSeries(String shape) {
    return 'Expected a non-empty array of $shape objects';
  }

  @override
  String get viewUiSkippedSeries => 'Expected an array of numbers; series skipped';

  @override
  String viewUiValuesCategories(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first values', one: '1 value');
    String _temp1 = intl.Intl.pluralLogic(second, locale: localeName, other: '$second categories', one: '1 category');
    return '$_temp0 for $_temp1; extra values dropped, missing values left blank';
  }

  @override
  String viewUiNonFiniteValues(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count non-finite values',
      one: '1 non-finite value',
    );
    return '$_temp0 left blank';
  }

  @override
  String get viewUiNoSeries => 'No series to draw';

  @override
  String viewUiDonutSeries(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count other series ignored',
      one: '1 other series ignored',
    );
    return 'Donut chart uses one series; $_temp0';
  }

  @override
  String get viewUiFirstSeries => 'Drawing only the first series';

  @override
  String viewUiSeriesLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first series', one: '1 series');
    return '$_temp0, exceeding the limit of $second';
  }

  @override
  String viewUiFirstSeriesCount(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit series', one: '1 series');
    return 'Showing only the first $_temp0';
  }

  @override
  String get viewUiNoFiniteValues => 'No finite values';

  @override
  String viewUiTruncated(String value) {
    return 'Truncated: $value';
  }

  @override
  String viewUiExpectedCompare(int limit, String shape) {
    return 'Expected an array of 2 to $limit $shape objects';
  }

  @override
  String viewUiItemLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first items', one: '1 item');
    return '$_temp0, exceeding the limit of $second';
  }

  @override
  String viewUiFirstItems(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit items', one: '1 item');
    return 'Showing only the first $_temp0';
  }

  @override
  String viewUiSkippedCompare(String shape) {
    return 'Expected $shape; item skipped';
  }

  @override
  String get viewUiSkippedItemLabel => 'Expected a non-empty string; item skipped';

  @override
  String viewUiRowLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first rows', one: '1 row');
    return '$_temp0, exceeding the limit of $second';
  }

  @override
  String get viewUiSkippedRow => 'Expected [name, value]; row skipped';

  @override
  String get viewUiNoItems => 'No items to draw';

  @override
  String viewUiFirstRows(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit rows', one: '1 row');
    return 'Showing only the first $_temp0 per item';
  }

  @override
  String viewUiExpectedSteps(String shape) {
    return 'Expected a non-empty array of $shape objects';
  }

  @override
  String viewUiStepLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first steps', one: '1 step');
    return '$_temp0, exceeding the limit of $second';
  }

  @override
  String viewUiFirstSteps(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit steps', one: '1 step');
    return 'Truncated: showing only the first $_temp0';
  }

  @override
  String viewUiSkippedStep(String shape) {
    return 'Expected $shape; step skipped';
  }

  @override
  String viewUiUnknownStatus(String value) {
    return 'Unknown status $value, drawn as todo; available: done, current, todo, failed';
  }

  @override
  String get viewUiNoSteps => 'No steps to draw';

  @override
  String viewUiUnknownCalloutTone(String value) {
    return 'Unknown tone $value, drawn as info; available: info, good, warn, bad';
  }

  @override
  String viewUiExpectedOptions(int limit, String shape) {
    return 'Expected an array of 1 to $limit $shape options';
  }

  @override
  String viewUiOptionLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first options', one: '1 option');
    return '$_temp0, exceeding the limit of $second';
  }

  @override
  String viewUiFirstOptions(int limit) {
    String _temp0 = intl.Intl.pluralLogic(limit, locale: localeName, other: '$limit options', one: '1 option');
    return 'Truncated: showing only the first $_temp0';
  }

  @override
  String viewUiDuplicateLabel(String value) {
    return 'Duplicate label $value; skipped';
  }

  @override
  String get viewUiNoOptions => 'No usable options';

  @override
  String viewUiSummaryBody(String value) {
    return '[View] $value';
  }

  @override
  String viewUiSummaryTitleBody(String first, String second) {
    return '[View] $first: $second';
  }

  @override
  String get viewUiSummaryInvalid => '[View] (formatting error, couldn’t display)';

  @override
  String viewUiSummaryText(String value) {
    return 'Text: $value';
  }

  @override
  String viewUiSummaryChart(String summary) {
    return 'Chart: $summary';
  }

  @override
  String viewUiSummaryCompare(String value) {
    return 'Compare: $value';
  }

  @override
  String viewUiSummarySteps(String value) {
    return 'Steps: $value';
  }

  @override
  String viewUiSummaryCallout(String value) {
    return 'Note: $value';
  }

  @override
  String viewUiSummaryOptions(String value) {
    return 'Options: $value';
  }

  @override
  String viewUiSummaryConfirm(String first, String second) {
    return 'Confirm: $first/$second';
  }

  @override
  String viewUiReplyChoice(String value) {
    return 'Select: $value';
  }

  @override
  String viewUiReplyConfirm(String value) {
    return 'Confirm: $value';
  }

  @override
  String viewUiReplyCancel(String value) {
    return 'Cancel: $value';
  }

  @override
  String viewUiReplyOther(String value) {
    return 'Other: $value';
  }

  @override
  String get viewUiFreeTextHint => 'Other (type your own)';

  @override
  String viewUiChosenOther(String value) {
    return 'Wrote: $value';
  }

  @override
  String viewUiChosen(String value) {
    return 'Selected: $value';
  }

  @override
  String get viewUiConfirmed => 'Confirmed';

  @override
  String viewUiConfirmedValue(String value) {
    return 'Confirmed: $value';
  }

  @override
  String viewUiCancelledValue(String value) {
    return 'Cancelled: $value';
  }

  @override
  String get viewUiReplied => 'Replied';

  @override
  String get viewUiGenerating => 'Generating view';

  @override
  String get viewUiReplyAfterEnd => 'Choose when the reply is complete';

  @override
  String get viewUiExpired => 'Expired';

  @override
  String get viewUiNotStarted => 'Not started';

  @override
  String get viewUiMultiple => 'Select multiple';

  @override
  String get viewSuggestWorkspace => 'Explore workspace';

  @override
  String get viewSuggestWorkspacePrompt =>
      'Check what files and projects are in the workspace and give me a brief overview.';

  @override
  String get viewSuggestWordCount => 'Write a script';

  @override
  String get viewSuggestWordCountPrompt =>
      'Write a Python script that finds the 20 most frequent words in a text file, then run it and show me the results.';

  @override
  String get viewSuggestNode => 'New project';

  @override
  String get viewSuggestNodePrompt =>
      'Create a Node.js project in the workspace with TypeScript and a minimal unit test.';

  @override
  String get viewSuggestGit => 'Explain Git';

  @override
  String get viewSuggestGitPrompt =>
      'Use a concrete example to explain the difference between git rebase and git merge, and when to use each.';

  @override
  String get viewSuggestWorkspaceHint => 'List files and projects';

  @override
  String get viewSuggestWordCountHint => 'Count words, then run it';

  @override
  String get viewSuggestNodeHint => 'Node.js with tests';

  @override
  String get viewSuggestGitHint => 'Rebase or merge?';

  @override
  String get viewTipNext => 'Next tip';

  @override
  String viewTipLabel(String value) {
    return 'Tip: $value';
  }

  @override
  String get viewTipSteer => 'While it works, long-press Send to steer, queue or interrupt';

  @override
  String get viewTipMidRun => 'You can message mid-run — it reads it at the next step';

  @override
  String get viewTipSlash => 'Type / for commands: compact the context, switch models and more';

  @override
  String get viewTipMention => 'Type @ to reference a workspace file or another chat';

  @override
  String get viewTipReplyMenu => 'Long-press a reply to copy, quote or regenerate it';

  @override
  String get viewTipEditResend => 'Long-press your own message to edit and resend — the original stays';

  @override
  String get viewTipQuote => 'Select part of a reply and tap Quote to ask about just that';

  @override
  String get viewTipTitleDetails => 'Tap the chat title for changes, files and a terminal';

  @override
  String get viewTipContextRing => 'The ring round + shows context use — tap it for details';

  @override
  String get viewTipDrawerMenu => 'Long-press a chat in the sidebar to pin, rename or archive it';

  @override
  String get viewTipSearch => 'On supported hosts, chat search checks message content too, not just titles';

  @override
  String get viewTipSettingsSearch => 'Long-press Settings in the sidebar to search settings';

  @override
  String get viewTipQuickPanel => 'Swipe left on a chat to open the quick panel';

  @override
  String get viewTipFolderNewChat => 'Long-press a folder in the sidebar to start a chat inside it';

  @override
  String get viewTipSwitchHost => 'Tap the host name at the sidebar\'s foot to switch to DSH on your computer';

  @override
  String get viewTipPasteImage => 'Screenshots and stickers from your keyboard can go straight into the composer';

  @override
  String get viewTipLauncher => 'Long-press the app icon to ask by voice or start a new chat';

  @override
  String get viewTipPetBubble => 'When the pet pops a bubble, tap it to jump to the chat that\'s waiting';

  @override
  String get viewTipPetPlay => 'Tap the pet three times to tickle it; long-press to swap it';

  @override
  String get viewTipActivityStrip => 'While it works, tap the status strip to see this turn\'s full trace';

  @override
  String get viewTipImageZoom => 'In the image viewer, double-tap or pinch to zoom; long-press to save';

  @override
  String get viewTipQueuedRecall => 'A queued message can be pulled back into the composer to edit';

  @override
  String get viewTipKeyboard => 'With a keyboard: Ctrl+Enter sends, Esc twice stops';

  @override
  String get viewTipShareIn => 'Share text or images from another app to DSH Pocket to start a chat';

  @override
  String get viewTipShareSelect => 'When sharing a chat, long-press and slide to pick several messages at once';

  @override
  String get viewTipChartDrag => 'Drag across a chart in a reply to read each point';

  @override
  String get viewTipCopyPath => 'Long-press a file in a changes card to copy its path';

  @override
  String get viewTipCompanion => 'The Companion Room lives in the Switch Host sheet';

  @override
  String get viewTipAnswerInline => 'When the AI asks you something, just type the answer in the composer';

  @override
  String get viewTipWallpaper => 'Wallpapers can be dragged, zoomed, blurred and dimmed';

  @override
  String get viewTipModelHere => 'Pick the model, preset and permissions right here — for this chat only';

  @override
  String get viewNewChatFolder => 'Folder';

  @override
  String get viewNewChatPresetTitle => 'Preset for this chat';

  @override
  String get viewNewChatPermissionTitle => 'Permissions for this chat';

  @override
  String get viewNewChatDefault => 'Default';

  @override
  String get viewNewChatUnavailable => 'Unavailable';

  @override
  String get viewNewChatChange => 'Change';

  @override
  String get viewNewChatModesFailed => 'Couldn’t set the preset or permissions. The message wasn’t sent.';

  @override
  String get viewGreetingMorning => 'Good morning';

  @override
  String get viewGreetingNoon => 'Good afternoon';

  @override
  String get viewGreetingAfternoon => 'Good afternoon';

  @override
  String get viewGreetingEvening => 'Good evening';

  @override
  String get viewGreetingNight => 'It’s late';

  @override
  String get viewEmptySubtitle => 'What would you like to do today?';

  @override
  String get viewEmptyStarting => 'Starting engine…';

  @override
  String get viewEmptyConnecting => 'Connecting to engine…';

  @override
  String get viewEmptyDisconnected => 'Engine not connected';

  @override
  String get viewEmptyReconnect => 'Reconnect';

  @override
  String viewEmptyWorkspace(String value) {
    return 'In “$value”';
  }

  @override
  String get viewEmptySwitchWorkspace => 'Switch workspace';

  @override
  String get viewEmptyHostDefaultDirectory => 'Host default folder';

  @override
  String get viewScheduleTitle => 'Automations';

  @override
  String get viewScheduleRefreshFailed => 'Couldn’t refresh';

  @override
  String get viewScheduleNone => 'No active automations';

  @override
  String viewScheduleNext(String value) {
    return 'Next $value';
  }

  @override
  String get viewScheduleUntitled => 'Untitled automation';

  @override
  String get viewScheduleSendFailed => 'Couldn’t send';

  @override
  String get viewScheduleEnded => 'Ended';

  @override
  String get viewScheduleUpcoming => 'Up next';

  @override
  String get viewScheduleSending => 'Sending…';

  @override
  String get viewScheduleRunNow => 'Run now';

  @override
  String get viewScheduleManage => 'Manage';

  @override
  String viewScheduleToday(String value) {
    return 'Today $value';
  }

  @override
  String viewScheduleTomorrow(String value) {
    return 'Tomorrow $value';
  }

  @override
  String viewScheduleYesterday(String value) {
    return 'Yesterday $value';
  }

  @override
  String viewScheduleWeekday(String first, String second) {
    return '$first $second';
  }

  @override
  String get viewScheduleDue => 'Due now';

  @override
  String viewScheduleDaysAhead(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count days', one: '1 day');
    return 'In $_temp0';
  }

  @override
  String viewScheduleDaysOverdue(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count days', one: '1 day');
    return '$_temp0 overdue';
  }

  @override
  String viewScheduleSingleLabel(String title) {
    return 'Automation: $title';
  }

  @override
  String viewScheduleCountLabel(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count automations', one: '1 automation');
    return '$_temp0';
  }

  @override
  String get viewModelSelect => 'Choose model';

  @override
  String get viewModelThinkingOff => 'Off';

  @override
  String get viewModelThinkingMinimal => 'Minimal';

  @override
  String get viewModelThinkingLow => 'Low';

  @override
  String get viewModelThinkingMedium => 'Medium';

  @override
  String get viewModelThinkingHigh => 'High';

  @override
  String get viewModelThinkingMax => 'Max';

  @override
  String viewModelLabel(String value) {
    return 'Model: $value';
  }

  @override
  String viewModelEffortLabel(String value) {
    return 'Thinking effort $value';
  }

  @override
  String get viewModelLoadFailed => 'Couldn’t load models';

  @override
  String get viewModelDisconnected => 'Engine not connected';

  @override
  String get viewModelConnectHint => 'Connect to choose a model';

  @override
  String get viewModelEffort => 'Thinking effort';

  @override
  String get viewModelKeyRequired => 'API key needed';

  @override
  String get viewModelProvidersHint => 'Supports DeepSeek and other model providers';

  @override
  String get viewModelEnterKey => 'Enter API key';

  @override
  String get viewModelAddProvider => 'Add provider';

  @override
  String get viewModelNone => 'No models available';

  @override
  String get viewModelKeyHint => 'Key may not be active yet or has expired';

  @override
  String get viewModelManageProviders => 'Manage providers';

  @override
  String get viewContinuePrompt => 'Continue the chat attached here:';

  @override
  String viewContinueRange(int first, int second, int third) {
    String _temp0 = intl.Intl.pluralLogic(third, locale: localeName, other: '$third turns', one: '1 turn');
    return 'Turns $first–$second of $_temp0';
  }

  @override
  String viewContinueHeader(String value) {
    return '> Shared DSH Pocket chat · $value\n';
  }

  @override
  String get viewContinueUser => '\n## User\n\n';

  @override
  String viewImageCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count images', one: '1 image');
    return '$_temp0';
  }

  @override
  String viewContinueAttachments(String value) {
    return '\n(Attachments: $value)\n';
  }

  @override
  String get viewContinueAssistant => '\n## Assistant\n\n';

  @override
  String get viewContinueInterrupted => '\n(Reply interrupted)\n';

  @override
  String get viewContinueFailed => '(Failed)';

  @override
  String get viewContinueDeclined => '(Declined)';

  @override
  String get viewContinueCancelled => '(Cancelled)';

  @override
  String get viewLinkWeek => '7 days';

  @override
  String get viewLinkMonth => '30 days';

  @override
  String get viewLinkForever => 'Forever';

  @override
  String get viewShareChat => 'Chat';

  @override
  String get viewShareNoPermission => 'No storage permission. Couldn’t save.';

  @override
  String get viewShareOpenFailed => 'Couldn’t open share sheet';

  @override
  String get viewShareLinkFailed => 'Couldn’t create link. Try again later.';

  @override
  String viewShareLinkText(String first, String second) {
    return '“$first” · DSH Pocket chat\n$second';
  }

  @override
  String get viewShareEmpty => 'This chat has no content yet';

  @override
  String viewShareMessageCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count messages', one: '1 message');
    return '$_temp0';
  }

  @override
  String viewShareToolCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tool calls', one: '1 tool call');
    return '$_temp0';
  }

  @override
  String get viewShareFileHint => 'Replay and continue in DSH Pocket';

  @override
  String get viewShareWebHint => 'Opens in any browser, even offline';

  @override
  String get viewShareMarkdownHint => 'Plain text, readable anywhere';

  @override
  String get viewShareLinkHint => 'End-to-end encrypted. The server can’t see your content.';

  @override
  String get viewSharePreview => 'Preview';

  @override
  String get viewShareWhole => 'Entire chat';

  @override
  String get viewShareScopeReply => 'This reply';

  @override
  String get viewShareScopePicked => 'Selected';

  @override
  String get viewShareThinking => 'Thinking';

  @override
  String get viewShareIncludeTools => 'Tool calls';

  @override
  String get viewShareChatFile => 'Chat file';

  @override
  String get viewShareWebPage => 'Web page';

  @override
  String get viewShareLink => 'Link';

  @override
  String get viewShareAsImage => 'Image';

  @override
  String get viewShareAsFile => 'File';

  @override
  String get viewShareAsText => 'Text';

  @override
  String get viewShareRedacted => 'Secrets hidden';

  @override
  String get viewShareAdjust => 'Edit';

  @override
  String viewShareTooLarge(int value) {
    return 'Over $value MB. Select fewer messages.';
  }

  @override
  String get viewShareCreateLink => 'Create link';

  @override
  String get viewShareStop => 'Stop sharing';

  @override
  String get viewShareStopTitle => 'Stop sharing?';

  @override
  String get viewShareStopped => 'Sharing stopped';

  @override
  String get viewQrCode => 'QR code';

  @override
  String viewShareTurn(int value) {
    return 'Turn $value';
  }

  @override
  String get viewReplayContinue => 'Continue chat';

  @override
  String viewReplayTurns(int first, int second) {
    return 'Turns $first–$second';
  }

  @override
  String viewReplaySeconds(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count sec', one: '1 sec');
    return '$_temp0';
  }

  @override
  String viewReplayMinutes(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count min', one: '1 min');
    return '$_temp0';
  }

  @override
  String get viewReplayFull => 'Full chat';

  @override
  String get viewReplayPause => 'Pause';

  @override
  String get viewReplayRestart => 'Replay';

  @override
  String get viewReplayPlay => 'Play';

  @override
  String viewReplaySpeed(int value) {
    return 'Speed $value×';
  }

  @override
  String get viewTemplatePaper => 'Paper';

  @override
  String get viewTemplateGlass => 'Glass';

  @override
  String get viewTemplateCard => 'Card';

  @override
  String get viewShareProjectQr => 'Project QR code';

  @override
  String get viewShareBrandLine => 'DSH on your phone · Scan to get it';

  @override
  String get viewShareBrandLineNoQr => 'DSH on your phone';

  @override
  String viewShareSteps(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count steps', one: '1 step');
    return '$_temp0';
  }

  @override
  String get viewShareWebSearch => 'Web search';

  @override
  String get viewShareOpenPage => 'Open web page';

  @override
  String get viewShareRunCommand => 'Run command';

  @override
  String get viewShareReadFile => 'View file';

  @override
  String get viewShareEditFile => 'Edit file';

  @override
  String get viewShareSubagent => 'Subagent';

  @override
  String get viewShareSkill => 'Use skill';

  @override
  String get viewSharePresentFiles => 'Present files';

  @override
  String get viewShareWorkflow => 'Workflow';

  @override
  String get viewSharePlugin => 'Call plugin';

  @override
  String get viewShareStars => 'Stars';

  @override
  String viewSharePluginTitle(String value) {
    return 'DSH plugin “$value”';
  }

  @override
  String viewShareInstallCommand(String value) {
    return 'Install: dsh plugin add $value';
  }

  @override
  String viewSharePhoneInstall(String value) {
    return 'Install on your phone: $value';
  }

  @override
  String get viewShareImages => 'Images';

  @override
  String get viewSharePickMessages => 'Select messages';

  @override
  String viewShareDoneCount(int count) {
    return 'Done ($count)';
  }

  @override
  String get viewShareImageMarker => '[Image]';

  @override
  String viewShareImagesMarker(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count images', one: '1 image');
    return '[$_temp0]';
  }

  @override
  String get viewShareYou => 'You';

  @override
  String get viewShareImageFailed => 'Couldn’t create image. Try again.';

  @override
  String get viewShareQuestion => 'Question';

  @override
  String get viewShareModelSteps => 'Model and steps';

  @override
  String get viewShareImagePreview => 'Share image preview';

  @override
  String get viewShareSaveImage => 'Save image';

  @override
  String viewScheduleHoursAhead(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count h', one: '1 h');
    return 'In $_temp0';
  }

  @override
  String viewScheduleHoursOverdue(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count h', one: '1 h');
    return '$_temp0 overdue';
  }

  @override
  String viewScheduleMinutesAhead(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count min', one: '1 min');
    return 'In $_temp0';
  }

  @override
  String viewScheduleMinutesOverdue(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count min', one: '1 min');
    return '$_temp0 overdue';
  }

  @override
  String viewScheduleSecondsAhead(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count sec', one: '1 sec');
    return 'In $_temp0';
  }

  @override
  String viewScheduleSecondsOverdue(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count sec', one: '1 sec');
    return '$_temp0 overdue';
  }

  @override
  String viewScheduleDate(String date, String clock) {
    return '$date $clock';
  }

  @override
  String viewScheduleYearDate(String year, String date, String clock) {
    return '$date, $year $clock';
  }

  @override
  String viewScheduleWeekdayName(String day) {
    String _temp0 = intl.Intl.selectLogic(day, {
      '1': 'Mon',
      '2': 'Tue',
      '3': 'Wed',
      '4': 'Thu',
      '5': 'Fri',
      '6': 'Sat',
      'other': 'Sun',
    });
    return '$_temp0';
  }

  @override
  String viewReplayDate(String month, int day) {
    String _temp0 = intl.Intl.selectLogic(month, {
      '1': 'Jan',
      '2': 'Feb',
      '3': 'Mar',
      '4': 'Apr',
      '5': 'May',
      '6': 'Jun',
      '7': 'Jul',
      '8': 'Aug',
      '9': 'Sep',
      '10': 'Oct',
      '11': 'Nov',
      '12': 'Dec',
      'other': '$month',
    });
    return '$_temp0 $day';
  }

  @override
  String viewReplayHours(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count h', one: '1 h');
    return '$_temp0';
  }

  @override
  String viewReplayHoursMinutes(int hours, int minutes) {
    String _temp0 = intl.Intl.pluralLogic(hours, locale: localeName, other: '$hours h', one: '1 h');
    String _temp1 = intl.Intl.pluralLogic(minutes, locale: localeName, other: '$minutes min', one: '1 min');
    return '$_temp0 $_temp1';
  }

  @override
  String viewUiHundredMillion(String value) {
    return '${value}B';
  }

  @override
  String viewUiTenThousand(String value) {
    return '${value}K';
  }

  @override
  String viewUiMillion(String value) {
    return '${value}M';
  }

  @override
  String get viewListSeparator => ', ';

  @override
  String get viewAttachmentSeparator => ', ';

  @override
  String viewUiInvalidJsonOffset(String message, int offset) {
    return 'Invalid JSON ($message, near character $offset)';
  }

  @override
  String get viewUiUnavailableChart => 'Can’t display chart';

  @override
  String get viewUiUnavailableMetric => 'Can’t display metric';

  @override
  String get viewUiUnavailableCompare => 'Can’t display comparison';

  @override
  String get viewUiUnavailableSteps => 'Can’t display steps';

  @override
  String get viewUiUnavailableCallout => 'Can’t display note';

  @override
  String get viewUiUnavailableOptions => 'Can’t display options';

  @override
  String get viewUiUnavailableConfirm => 'Can’t display confirmation';

  @override
  String get viewUiUnavailableText => 'Can’t display text';

  @override
  String get viewUiUnavailableGroup => 'Can’t display this group';

  @override
  String get viewUiUnavailablePart => 'Can’t display this section';

  @override
  String viewScheduleSingleNextLabel(String title, String when) {
    return 'Automation: $title, next $when';
  }

  @override
  String viewScheduleCountNextLabel(int count, String when) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count automations', one: '1 automation');
    return '$_temp0, next $when';
  }

  @override
  String get viewUiSkippedStepLabel => 'Expected a string; step skipped';

  @override
  String viewLabeledValue(String label, String value) {
    return '$label: $value';
  }

  @override
  String viewDescribedValue(String label, String description) {
    return '$label, $description';
  }

  @override
  String get viewSemicolonSeparator => '; ';

  @override
  String viewChartSemantics(String kind, String data) {
    return '$kind. $data';
  }

  @override
  String viewMetricSemantics(String label, String value) {
    return '$label $value';
  }

  @override
  String viewMetricCaptionSemantics(String label, String value, String caption) {
    return '$label $value, $caption';
  }

  @override
  String viewScheduleZone(String rule, String city, String offset) {
    return '$rule ($city · $offset)';
  }

  @override
  String viewContinueNotice(String text) {
    return '\n($text)\n';
  }

  @override
  String viewShareAltMarker(String alt) {
    return '[$alt]';
  }

  @override
  String get viewModelThinkingXhigh => 'Extra high';

  @override
  String viewUiDialectWebOnly(String kind) {
    return '$kind · View in DSH Web';
  }

  @override
  String get viewUiDialectKindInteractive => 'Interactive part';

  @override
  String get viewUiDialectKindChart => 'Chart';

  @override
  String get viewUiDialectKindDiagram => 'Diagram';

  @override
  String get viewUiDialectKindImage => 'Image';

  @override
  String get viewUiDialectKindAudio => 'Audio';

  @override
  String get viewUiDialectKindVideo => 'Video';

  @override
  String get viewUiDialectKindScene => '3D scene';

  @override
  String get viewUiDialectKindFiles => 'File tree';

  @override
  String get viewUiDialectKindMap => 'Map';

  @override
  String get viewUiDialectKindOther => 'This part';

  @override
  String get viewUiDialectInvalid => 'This block shows in DSH Web';

  @override
  String get viewUiDialectNote => 'Shown in DSH Web';

  @override
  String get viewShowSource => 'View source';

  @override
  String get viewShowRendered => 'View rendered';

  @override
  String get viewPageClosed => 'Page closed';

  @override
  String get viewPreviewBackdrop => 'Change background';

  @override
  String get viewAudioUnsupported => 'Can’t play this audio directly on this device';

  @override
  String viewZipSummary(int count, String size) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count files', one: '1 file');
    return '$_temp0 · $size unpacked';
  }

  @override
  String get viewZipFilter => 'Filter files';

  @override
  String get viewZipNoMatch => 'No matching files';

  @override
  String get viewZipEmpty => 'This archive is empty';

  @override
  String get viewZipUnreadable => 'Couldn’t read what’s in this archive';

  @override
  String get viewZipEncrypted => 'Encrypted';

  @override
  String get viewAudioBack => 'Back 15 seconds';

  @override
  String get viewAudioForward => 'Forward 15 seconds';

  @override
  String get viewPlaybackSpeed => 'Playback speed';

  @override
  String get viewUiPlotRange => 'Write the range as [min, max]';

  @override
  String get viewUiPlotEmpty => 'Nothing to draw: no function, point or mark';

  @override
  String get viewUiQuizAnswer => 'answer must name an option: its index from 0, or its text';

  @override
  String viewUiSummaryPlot(String value) {
    return 'Plot: $value';
  }

  @override
  String viewUiSummaryQuiz(String value) {
    return 'Quiz: $value';
  }

  @override
  String viewUiReplyForm(String value) {
    return 'Submit: $value';
  }

  @override
  String get viewUiSubmitted => 'Submitted';

  @override
  String viewUiSubmittedValue(String value) {
    return 'Submitted: $value';
  }

  @override
  String get viewUiSubmitAfterEnd => 'Submit when the reply is complete';

  @override
  String get viewUiQuizCorrect => 'Correct';

  @override
  String get viewUiQuizWrong => 'Not quite';

  @override
  String viewUiQuizAnswerIs(String value) {
    return 'Answer: $value';
  }

  @override
  String get viewUiQuizCheck => 'Check';

  @override
  String get viewUiQuizRetry => 'Try again';

  @override
  String get viewUiQuizPickAll => 'Pick all that apply';

  @override
  String get viewChartArea => 'Area chart';

  @override
  String get viewArtifactChanged => 'The file changed while it was being read';

  @override
  String get magpieConnectTitle => 'Connect Magpie Go';

  @override
  String get magpieConnectBody =>
      'Read the models from the local Magpie and create or update the Magpie provider in DSH Pocket. Other providers stay unchanged.';

  @override
  String get magpieConnectUnavailable => 'No models were returned by the local Magpie. Start Magpie Go first.';

  @override
  String magpieConnectSuccess(int count) {
    return 'Magpie connected with $count models.';
  }

  @override
  String magpieConnectFailed(String error) {
    return 'Couldn’t connect Magpie: $error';
  }

  @override
  String get magpieConnectApi => 'Import by API';

  @override
  String get magpieConnectProvider => 'Import by provider';

  @override
  String get magpieConnectClean => 'Remove Magpie providers first';

  @override
  String get magpieConnectCleanHint =>
      'Deletes every Magpie-managed route before importing, to clear what an earlier import left behind';

  @override
  String get magpieConnectConflict => 'The Magpie route changed during import. Please review it and try again.';

  @override
  String get magpieProgressDiscover => 'Reading the model list…';

  @override
  String get magpieProgressReadMeta => 'Reading model details…';

  @override
  String magpieProgressWriteRoute(String route, int count) {
    return 'Writing $route ($count models)';
  }

  @override
  String magpieProgressRemoveRoute(String route) {
    return 'Removing $route';
  }

  @override
  String get magpieProgressSaveKey => 'Saving the credential…';

  @override
  String magpieProgressSteps(int done, int total) {
    return 'Step $done / $total';
  }

  @override
  String get viewAppUntitled => 'Mini app';

  @override
  String get viewAppStreaming => 'Writing a mini app';

  @override
  String get viewAppWriting => 'Writing';

  @override
  String viewAppLines(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count lines', one: '1 line');
    return '$_temp0';
  }

  @override
  String get viewAppIncomplete => 'The mini app wasn’t finished';

  @override
  String viewAppTooLarge(int size, int limit) {
    return 'This mini app is $size KB, over the $limit KB limit, so it didn’t run';
  }

  @override
  String get viewAppUnsupported => 'Mini apps can’t run on this device. Here’s its source.';

  @override
  String get viewAppStarting => 'Starting the mini app';

  @override
  String get viewAppTapToRun => 'Tap to run';

  @override
  String get viewAppInFullscreen => 'Running full screen';

  @override
  String get viewAppFullscreen => 'Full screen';

  @override
  String get viewAppReload => 'Run again';

  @override
  String get viewAppSource => 'Source';

  @override
  String get viewAppClosed => 'Mini app stopped';

  @override
  String viewAppErrors(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count errors', one: '1 error');
    return '$_temp0';
  }

  @override
  String get viewAppFix => 'Ask AI to fix';

  @override
  String viewAppFixMessage(String title, String errors) {
    return 'The mini app “$title” ran into errors:\n$errors\nPlease fix them and send the complete dsh-app again.';
  }

  @override
  String viewAppOpenLink(String host) {
    return 'Open $host in the browser?';
  }

  @override
  String get viewAppOk => 'OK';

  @override
  String get viewAppLeft => 'The app tried to leave its page and was loaded again';

  @override
  String get viewChartScatter => 'Scatter chart';

  @override
  String get viewChartBubble => 'Bubble chart';

  @override
  String get viewChartRadar => 'Radar chart';

  @override
  String get viewChartGauge => 'Gauge';

  @override
  String get viewChartHeatmap => 'Heatmap';

  @override
  String get viewChartStackedBar => 'Stacked bar chart';

  @override
  String get viewChartStackedHorizontalBar => 'Stacked horizontal bar chart';

  @override
  String get viewChartStackedArea => 'Stacked area chart';

  @override
  String get viewChartCombo => 'Bar and line chart';

  @override
  String viewChartUnitRight(String value) {
    return 'Right axis: $value';
  }

  @override
  String viewChartAxisTitle(String label, String unit) {
    return '$label ($unit)';
  }

  @override
  String get viewChartX => 'x';

  @override
  String get viewChartY => 'y';

  @override
  String get viewChartSize => 'Size';

  @override
  String viewChartTarget(String value) {
    return 'Target $value';
  }

  @override
  String get viewChartNoData => 'No data';

  @override
  String viewChartPointsSemantics(int count, String xLow, String xHigh, String yLow, String yHigh) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count points', one: '1 point');
    return '$_temp0, x from $xLow to $xHigh, y from $yLow to $yHigh';
  }

  @override
  String viewChartTrendSemantics(String value) {
    return 'trend slope $value';
  }

  @override
  String viewChartGaugeSemantics(String value, String low, String high) {
    return '$value, range $low to $high';
  }

  @override
  String viewChartHeatSemantics(int rows, int columns, String high, String low) {
    String _temp0 = intl.Intl.pluralLogic(rows, locale: localeName, other: '$rows rows', one: '1 row');
    String _temp1 = intl.Intl.pluralLogic(columns, locale: localeName, other: '$columns columns', one: '1 column');
    return '$_temp0 × $_temp1, highest $high, lowest $low';
  }

  @override
  String viewChartSummaryPoints(String kind, int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count points', one: '1 point');
    return '$kind, $_temp0';
  }

  @override
  String viewChartSummaryHeat(int rows, int columns, String where, String value) {
    return 'Heatmap $rows×$columns, highest $where=$value';
  }

  @override
  String viewChartUnknownKind(String value) {
    return 'Unknown chart $value, drawn as bars; available: bar, hbar, line, area, donut, scatter, radar, gauge, heatmap, gantt, funnel, waterfall, boxplot, candlestick';
  }

  @override
  String viewChartRadarAxes(int count) {
    return 'A radar chart needs 3–12 axes (categories), this one has $count; drawn as bars';
  }

  @override
  String get viewChartStackedKinds => 'Only bar, hbar and area charts stack; stacked ignored';

  @override
  String get viewChartSkippedPoints => 'Expected an array of points, each with an x and a y; series skipped';

  @override
  String viewChartBadPoints(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count points lack', one: '1 point lacks');
    return '$_temp0 a finite x and y; skipped';
  }

  @override
  String viewChartPointLimit(int first, int second) {
    String _temp0 = intl.Intl.pluralLogic(first, locale: localeName, other: '$first points', one: '1 point');
    return '$_temp0, exceeding the limit of $second';
  }

  @override
  String viewChartGaugeRange(String low, String high) {
    return 'max must be above min; using $low to $high';
  }

  @override
  String viewChartBadBands(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count bands lack', one: '1 band lacks');
    return '$_temp0 to or tone; ignored';
  }

  @override
  String get viewChartExpectedMatrix => 'Expected rows of numbers (an array of arrays)';

  @override
  String viewChartHeatLimit(int max, int maxRows, int maxColumns, int rows, int columns) {
    return 'A heatmap holds at most $maxRows rows, $maxColumns columns and $max cells; drawing only the first $rows rows and $columns columns';
  }

  @override
  String viewChartFirstCells(int rows, int columns) {
    return 'Drawing only the first $rows × $columns cells';
  }

  @override
  String get viewChartGantt => 'Gantt chart';

  @override
  String get viewChartFunnel => 'Funnel chart';

  @override
  String get viewChartWaterfall => 'Waterfall chart';

  @override
  String get viewChartBoxplot => 'Box plot';

  @override
  String get viewChartCandlestick => 'Candlestick chart';

  @override
  String get viewChartToday => 'Today';

  @override
  String get viewChartMilestone => 'Milestone';

  @override
  String get viewChartProgress => 'Progress';

  @override
  String viewChartDayCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count days', one: '1 day');
    return '$_temp0';
  }

  @override
  String viewChartHoursText(String value) {
    return '$value h';
  }

  @override
  String viewChartDateRange(String from, String to) {
    return '$from – $to';
  }

  @override
  String viewChartTaskSemantics(String name, String from, String to) {
    return '$name: $from to $to';
  }

  @override
  String viewChartProgressSemantics(String value) {
    return 'progress $value';
  }

  @override
  String viewChartMilestoneSemantics(String name, String at) {
    return '$name: $at, milestone';
  }

  @override
  String viewChartSummaryGantt(int count, String from, String to) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Gantt chart, $count tasks',
      one: 'Gantt chart, 1 task',
    );
    return '$_temp0, $from to $to';
  }

  @override
  String get viewChartShareOfFirst => 'Of the first stage';

  @override
  String get viewChartConversion => 'Conversion';

  @override
  String viewChartStageSemantics(String label, String value, String rate) {
    return '$label $value, conversion $rate';
  }

  @override
  String get viewChartRunningTotal => 'Running total';

  @override
  String viewChartStepSemantics(String label, String change, String total) {
    return '$label $change, running total $total';
  }

  @override
  String viewChartTotalSemantics(String label, String total) {
    return '$label: total $total';
  }

  @override
  String get viewChartMin => 'Min';

  @override
  String get viewChartQ1 => 'Q1';

  @override
  String get viewChartMedian => 'Median';

  @override
  String get viewChartQ3 => 'Q3';

  @override
  String get viewChartMax => 'Max';

  @override
  String viewChartOutliers(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count outliers', one: '1 outlier');
    return '$_temp0';
  }

  @override
  String viewChartSampleCount(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count values', one: '1 value');
    return '$_temp0';
  }

  @override
  String viewChartBoxSemantics(String label, String min, String q1, String median, String q3, String max) {
    return '$label: min $min, Q1 $q1, median $median, Q3 $q3, max $max';
  }

  @override
  String viewChartMedianOf(String label, String value) {
    return '$label median $value';
  }

  @override
  String get viewChartOpen => 'Open';

  @override
  String get viewChartHigh => 'High';

  @override
  String get viewChartLow => 'Low';

  @override
  String get viewChartClose => 'Close';

  @override
  String get viewChartVolume => 'Volume';

  @override
  String get viewChartChange => 'Change';

  @override
  String viewChartCandleSemantics(
    int count,
    String from,
    String to,
    String high,
    String low,
    String close,
    String change,
  ) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count candles', one: '1 candle');
    return '$_temp0, $from to $to: high $high, low $low, last close $close, change $change';
  }

  @override
  String viewChartSummaryCandles(int count, String close, String change) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count candles', one: '1 candle');
    return '$_temp0, last close $close ($change)';
  }

  @override
  String get viewChartExpectedTasks => 'Expected an array of tasks, each with a name, a start, and an end or days';

  @override
  String viewChartBadTasks(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tasks have', one: '1 task has');
    return '$_temp0 no readable start date (such as 2026-12-01); skipped';
  }

  @override
  String viewChartTaskSwapped(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count tasks end', one: '1 task ends');
    return '$_temp0 before they start; swapped';
  }

  @override
  String get viewChartBadDate => 'Expected a date, such as 2026-12-01';

  @override
  String viewChartItemLimit(int count, int limit) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count items', one: '1 item');
    return '$_temp0, over the limit of $limit';
  }

  @override
  String viewChartFirstItems(int limit) {
    return 'Drawing only the first $limit';
  }

  @override
  String get viewChartExpectedStages => 'Expected an array of stages, each with a label and a value';

  @override
  String viewChartNegativeStages(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count stages are', one: '1 stage is');
    return '$_temp0 below 0; drawn as 0';
  }

  @override
  String get viewChartExpectedSteps =>
      'Expected an array of steps, each with a label and a value; mark a total with total: true';

  @override
  String get viewChartExpectedBoxes => 'Expected boxes, each with values, or min, q1, median, q3 and max';

  @override
  String viewChartBadBoxes(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count boxes have', one: '1 box has');
    return '$_temp0 no numbers to read; skipped';
  }

  @override
  String viewChartBoxOrder(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count boxes have', one: '1 box has');
    return '$_temp0 its five numbers out of order; sorted';
  }

  @override
  String viewChartBoxValueLimit(int limit) {
    return 'Reading at most $limit values per box';
  }

  @override
  String get viewChartExpectedCandles => 'Expected an array of candles, each with t, o, h, l and c';

  @override
  String viewChartBadCandles(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count candles lack',
      one: '1 candle lacks',
    );
    return '$_temp0 a finite open, high, low and close; skipped';
  }

  @override
  String viewChartCandleRange(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count candles have', one: '1 candle has');
    return '$_temp0 a high or low inside its open and close; widened';
  }

  @override
  String viewChartLastCandles(int limit) {
    return 'Drawing only the latest $limit';
  }

  @override
  String get viewChartOutliersName => 'Outliers';

  @override
  String get viewChartCountName => 'Values';

  @override
  String get viewChartQuartiles => 'Quartiles';

  @override
  String get viewChartWhiskers => 'Whiskers';

  @override
  String viewChartLongTasks(int count, int years) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count tasks are longer than $years years; drawn as $years years',
      one: '1 task is longer than $years years; drawn as $years years',
    );
    return '$_temp0';
  }

  @override
  String get viewFullOpen => 'View full screen';

  @override
  String get viewFullReset => 'Reset view';

  @override
  String get viewFullPlotHint => 'Pinch to zoom · drag to pan · double-tap to reset';

  @override
  String get viewFullChartHint => 'Pinch to zoom · swipe sideways';

  @override
  String get viewFullChart => 'Chart';

  @override
  String get viewFullPlot => 'Plot';

  @override
  String get viewFullTable => 'Table';

  @override
  String get viewCardShareImage => 'Share image';

  @override
  String get viewCardCopyText => 'Copy text';

  @override
  String get viewCardCopyData => 'Copy data';

  @override
  String viewTimerAlarmText(String length) {
    return '$length done';
  }

  @override
  String viewTimerAlarmHours(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count hours', one: '1 hour');
    return '$_temp0';
  }

  @override
  String viewTimerAlarmMinutes(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count minutes', one: '1 minute');
    return '$_temp0';
  }

  @override
  String viewTimerAlarmSeconds(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count seconds', one: '1 second');
    return '$_temp0';
  }

  @override
  String get viewTimerAlarmChannel => 'Timers';

  @override
  String get viewTimerAlarmOff =>
      'Notifications are off, so a timer can\'t tell you it\'s done while DSH Pocket is in the background';

  @override
  String get viewTimerAlarmSettings => 'Turn on';

  @override
  String get viewUiTimerStart => 'Start';

  @override
  String get viewUiTimerPause => 'Pause';

  @override
  String get viewUiTimerResume => 'Resume';

  @override
  String get viewUiTimerReset => 'Reset';

  @override
  String get viewUiTimerPaused => 'Paused';

  @override
  String get viewUiTimerDone => 'Time\'s up';

  @override
  String viewUiTimerDays(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'days', one: 'day');
    return '$_temp0';
  }

  @override
  String get viewUiTimerLeftTitle => 'Countdown';

  @override
  String get viewUiTimerSinceTitle => 'Since';

  @override
  String viewUiTimerLeft(int days, String rest) {
    String _temp0 = intl.Intl.pluralLogic(days, locale: localeName, other: '$days days', one: '1 day');
    return '$_temp0 $rest left';
  }

  @override
  String viewUiTimerSince(int days, String rest) {
    String _temp0 = intl.Intl.pluralLogic(days, locale: localeName, other: '$days days', one: '1 day');
    return '$_temp0 $rest ago';
  }

  @override
  String get viewUiTimerUntil => 'A countdown needs a time it can read (such as 2026-12-31T00:00:00+08:00)';

  @override
  String get viewUiTimerSeconds => 'A timer runs from 1 second to 1 day';

  @override
  String viewUiSummaryTimer(String value) {
    return 'Timer: $value';
  }

  @override
  String viewUiChecklistFirst(int limit) {
    return 'Showing the first $limit items';
  }

  @override
  String viewUiChecklistProgress(int done, int total) {
    return '$done/$total';
  }

  @override
  String get viewUiChecklistAllDone => 'All done';

  @override
  String get viewUiChecklistClear => 'Clear ticks';

  @override
  String viewUiSummaryChecklist(String value) {
    return 'Checklist: $value';
  }

  @override
  String viewUiSummaryApp(String value) {
    return '[Mini app] $value';
  }

  @override
  String get visitCalendarTitle => 'Days you came by';

  @override
  String get visitStreakLabel => 'In a row';

  @override
  String visitDaysUnit(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'days', one: 'day');
    return '$_temp0';
  }

  @override
  String get visitThisMonth => 'This month';

  @override
  String get visitInAll => 'In all';

  @override
  String get visitMonthPrevious => 'Previous month';

  @override
  String get visitMonthNext => 'Next month';

  @override
  String visitDayCame(String date) {
    return '$date, came by';
  }

  @override
  String get visitMilestoneFirst => 'Your first bubble — welcome to the sea';

  @override
  String get visitMilestone3 => 'Three days in a row — the whale remembers you';

  @override
  String get visitMilestone7 => 'A whole week — a familiar face by the sea';

  @override
  String get visitMilestone14 => 'Two weeks straight — even the waves know you';

  @override
  String get visitMilestone30 => 'Thirty days — a month of bubbles';

  @override
  String get visitMilestone100 => 'A hundred days — part of this sea is yours';

  @override
  String get visitMilestone365 => 'A whole year — thank you for every day';

  @override
  String visitTopLine(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count days here', one: '$count day here');
    return '$_temp0';
  }

  @override
  String visitStarsLine(int stars) {
    final intl.NumberFormat starsNumberFormat = intl.NumberFormat.decimalPattern(localeName);
    final String starsString = starsNumberFormat.format(stars);

    return '$starsString stars on GitHub';
  }

  @override
  String get talkHeatPastYear => 'Conversations this past year';

  @override
  String talkHeatTurnsUnit(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: 'turns', one: 'turn');
    return '$_temp0';
  }

  @override
  String get talkHeatLess => 'Less';

  @override
  String get talkHeatMore => 'More';

  @override
  String talkHeatBest(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: 'Most in a day: $count turns',
      one: 'Most in a day: 1 turn',
    );
    return '$_temp0';
  }

  @override
  String get talkHeatEmpty => 'Have a chat and today\'s square lights up';

  @override
  String get talkHeatFilling => 'Reading back earlier chats…';

  @override
  String get voiceSettingsTitle => 'Voice';

  @override
  String get voiceModeAuto => 'Automatic';

  @override
  String get voiceModeSystem => 'System';

  @override
  String get voiceModeEngine => 'Voice model';

  @override
  String get voiceModeAutoHint =>
      'Uses DeepSeek when you’re signed in or have an API key, otherwise the voice model or the phone’s service';

  @override
  String get voiceModeSystemHint => 'Use the recognition service selected on this phone';

  @override
  String get voiceModeEngineHint => 'Recognizes speech with the engine’s voice model';

  @override
  String get voiceRemoteHint =>
      'Send recordings to the current remote host for recognition by its model or cloud service';

  @override
  String get voiceRemoteNotReady =>
      'Speech recognition isn’t ready on this host. Check voice settings or choose another method.';

  @override
  String get voiceRemoteUnavailable => 'Speech recognition isn’t supported or enabled on this host';

  @override
  String get voiceRemoteFooter =>
      'Downloading a model or changing the host’s default service won’t change the recognition method above.';

  @override
  String get voiceRemoteCloud => 'Cloud service';

  @override
  String get voiceRemoteUse => 'Set default';

  @override
  String get voiceFallbackStarted => 'Switched to the voice model. Please speak again.';

  @override
  String get voiceChooseSystem => 'Select a speech recognition service in system settings';

  @override
  String get voiceConfigureEngine => 'Download the voice model in voice settings first';

  @override
  String get voiceConfigureEither => 'The phone’s service isn’t available. Download the voice model in voice settings.';

  @override
  String get voiceErrorNetworkTimeout => 'Speech recognition timed out. Check your connection.';

  @override
  String get voiceErrorNetwork => 'Speech recognition could not connect to the network';

  @override
  String get voiceErrorAudio => 'Audio recording failed. Check the microphone.';

  @override
  String get voiceErrorServer => 'The system speech service failed. Try again later.';

  @override
  String get voiceErrorClient => 'Could not start system recognition. Check the speech service.';

  @override
  String get voiceErrorSpeechTimeout => 'No speech was detected. Please speak again.';

  @override
  String get voiceErrorNoMatch => 'Didn’t catch that. Try again.';

  @override
  String get voiceErrorBusy => 'The system speech service is busy. Try again later.';

  @override
  String get voiceErrorPermission => 'Voice input needs microphone access';

  @override
  String get voiceErrorTooManyRequests => 'Too many speech requests. Try again later.';

  @override
  String get voiceErrorDisconnected => 'The system speech service disconnected';

  @override
  String get voiceErrorLanguageUnsupported => 'System recognition does not support this language';

  @override
  String get voiceErrorLanguageUnavailable => 'Download this language in the speech service first';

  @override
  String get voiceErrorSupportCheck => 'The speech service cannot check recognition support';

  @override
  String get voiceErrorDownloadEvents => 'The speech service cannot report model download progress';

  @override
  String voiceErrorUnknown(int code) {
    return 'Speech service error $code. Try another recognition service.';
  }

  @override
  String get voiceSettingsFailed => 'Couldn’t read speech settings. Try again.';

  @override
  String get voiceModeSection => 'Recognition';

  @override
  String get voiceModelSection => 'Voice model';

  @override
  String get voiceModelFooter =>
      'Once downloaded, Chinese, English, Cantonese, Japanese and Korean are recognized on the phone; recordings stay on it.';

  @override
  String get voiceModelWaiting => 'Available once the engine is running';

  @override
  String get voiceModelUnsupported => 'This engine has no voice model';

  @override
  String get voiceModelAbsent => 'Not downloaded';

  @override
  String get voiceModelDownloading => 'Downloading';

  @override
  String get voiceModelPreparing => 'Checking and loading';

  @override
  String get voiceModelReady => 'Ready';

  @override
  String get voiceModelFailed => 'Download failed';

  @override
  String voiceModelBytes(String done, String total) {
    return '$done of $total';
  }

  @override
  String voiceModelReadyNote(String size) {
    return 'Uses $size; works offline';
  }

  @override
  String voiceModelAbsentNote(String size) {
    return 'About $size to download';
  }

  @override
  String get voiceModelWaitingNote => 'The download starts once the engine is running';

  @override
  String get voiceModelFailNetwork => 'Couldn’t reach the download source';

  @override
  String get voiceModelFailTimeout => 'The download stopped making progress';

  @override
  String get voiceModelFailCertificate => 'Secure connection failed; check the phone’s date';

  @override
  String get voiceModelFailServer => 'The download source is unavailable for now';

  @override
  String get voiceModelFailIntegrity => 'The files didn’t pass verification';

  @override
  String voiceModelFailStorage(String size) {
    return 'Not enough storage; about $size more is needed';
  }

  @override
  String get voiceModelFailEngine => 'The engine didn’t respond';

  @override
  String get voiceModelFailUnknown => 'The download didn’t finish';

  @override
  String get voiceModelDownload => 'Download';

  @override
  String get voiceModelResume => 'Resume';

  @override
  String get voiceModelRedownload => 'Re-download';

  @override
  String get voiceModelMeteredTitle => 'Download over mobile data?';

  @override
  String voiceModelMeteredBody(String size) {
    return 'The voice model is about $size and will use mobile data.';
  }

  @override
  String get voiceModelDeleteTitle => 'Delete the voice model?';

  @override
  String get voiceModelDeleteBody =>
      'Voice input will use the phone’s service. You can download the model again any time.';

  @override
  String get voiceModelDeleteFailed => 'Couldn’t delete the voice model. Try again.';

  @override
  String get voiceModelDeleteStopping => 'The download is still stopping. Delete again in a moment.';

  @override
  String voiceModelStartedToast(String size) {
    return 'Downloading the voice model · about $size';
  }

  @override
  String voiceModelResumedToast(String size) {
    return 'Resuming the voice model · about $size left';
  }

  @override
  String get voiceModelReadyToast => 'Voice input is ready';

  @override
  String voiceModelFailedToast(String reason) {
    return 'Voice model download failed: $reason';
  }

  @override
  String voiceModelNoticeDownloading(int percent) {
    return 'Downloading the voice model $percent%';
  }

  @override
  String get voiceModelNoticePreparing => 'Checking the voice model';

  @override
  String get voiceModelNoticeFailed => 'Voice model download failed. Open the app to retry.';

  @override
  String get voiceModeDeepseek => 'DeepSeek';

  @override
  String get voiceModeDeepseekHint => 'DeepSeek’s recognizer, paid by your signed-in account or API key';

  @override
  String get voiceModeCloud => 'Another cloud service';

  @override
  String get voiceModeCloudHint => 'An OpenAI-compatible transcription API, such as Whisper or SiliconFlow';

  @override
  String get voiceCloudSection => 'Cloud recognition service';

  @override
  String get voiceCloudFooter => 'Recordings are sent to this service. The key stays on this phone.';

  @override
  String get voiceCloudBaseHelper => 'Up to /v1; the app calls …/audio/transcriptions';

  @override
  String get voiceCloudModelHelper => 'For example whisper-1 or FunAudioLLM/SenseVoiceSmall';

  @override
  String get voiceScribeReadFailed => 'Could not read voice settings. Retry.';

  @override
  String get voiceScribeSavedReadFailed => 'Saved. Refresh to see the latest settings.';

  @override
  String get voiceScribeSaveUnconfirmed => 'Couldn’t confirm the save. Refresh or retry.';

  @override
  String get voiceScribeTitle => 'Voice settings';

  @override
  String get voiceScribePolishPrompt => 'Polish prompt';

  @override
  String get voiceScribeLanguage => 'Recognition language';

  @override
  String get voiceScribeRefresh => 'Refresh';

  @override
  String get voiceScribeHostChanged => 'The connection changed. Reopen to continue.';

  @override
  String get voiceScribeUnsupported => 'Voice settings aren’t available on this connection.';

  @override
  String get voiceScribePluginDefault => 'Default';

  @override
  String get voiceScribeBuiltInPrompt => 'Built-in prompt';

  @override
  String get voiceScribeProviders => 'Recognition services';

  @override
  String get voiceScribeKeySet => 'Key set';

  @override
  String get voiceScribeNoKey => 'No key';

  @override
  String get voiceScribeHotwords => 'Hotwords';

  @override
  String voiceScribeHotwordRules(int count) {
    String _temp0 = intl.Intl.pluralLogic(count, locale: localeName, other: '$count rules', one: '1 rule');
    return '$_temp0';
  }

  @override
  String get wallpaperTitle => 'Wallpaper';

  @override
  String get wallpaperDefault => 'Default';

  @override
  String get wallpaperCustom => 'Custom';

  @override
  String get wallpaperFrame => 'Reposition';

  @override
  String get wallpaperBlur => 'Blur';

  @override
  String get wallpaperLighten => 'Lighten';

  @override
  String get wallpaperDim => 'Dim';

  @override
  String get wallpaperGuard => 'Keep text readable';

  @override
  String get wallpaperGuardHint =>
      'Off: blur and brightness follow the sliders exactly, and at 0 you get the original picture';

  @override
  String get wallpaperGuardMotionHint =>
      'While an animation plays, only text colours are adjusted; nothing is laid over the picture';

  @override
  String get wallpaperPlay => 'Play animation';

  @override
  String get wallpaperPlayHint => 'Shows the first frame when motion is reduced';

  @override
  String get wallpaperPlayVideo => 'Play video';

  @override
  String get wallpaperPlayVideoHint => 'Shows the first frame when motion is reduced or in Lightweight mode';

  @override
  String get wallpaperVolume => 'Video sound';

  @override
  String get wallpaperReplaceMedia => 'Replace picture or video';

  @override
  String get wallpaperReplace => 'Replace picture';

  @override
  String get wallpaperPreview => 'Preview';

  @override
  String get wallpaperPreviewPaused => 'Preview · Motion paused';

  @override
  String get wallpaperPreviewReducedMotion => 'Preview · First frame (reduced motion)';

  @override
  String get wallpaperPreviewLightweight => 'Preview · First frame (Lightweight mode)';

  @override
  String get wallpaperFooter =>
      'Shown on home, in chats and in the drawer. Lighten applies in light mode, Dim in dark mode. PNG, JPEG, WebP or GIF, up to 15 MB.';

  @override
  String get wallpaperFooterMedia =>
      'Shown on home, in chats and in the drawer. Lighten applies in light mode, Dim in dark mode. Pictures (PNG, JPEG, WebP or GIF) up to 15 MB, MP4 videos up to 30 MB; a video loops, with its sound off unless you turn it up.';

  @override
  String get wallpaperChanged => 'Wallpaper changed';

  @override
  String get wallpaperTooLarge => 'The picture is over 15 MB';

  @override
  String get wallpaperOverLimit => 'The file is over 30 MB';

  @override
  String get wallpaperUnsupported => 'Use a PNG, JPEG, WebP or GIF';

  @override
  String get wallpaperUnsupportedMedia => 'Use a PNG, JPEG, WebP, GIF or MP4';

  @override
  String get wallpaperUnreadable => 'Couldn’t read this picture';

  @override
  String get wallpaperUnavailable => 'Couldn’t open your photos';

  @override
  String get wallpaperBroken => 'Can’t be read';

  @override
  String get wallpaperEditorHint => 'Drag or pinch';

  @override
  String get wallpaperEditorReset => 'Reset';

  @override
  String get wallpaperSampleTitle => 'A weekend by the sea';

  @override
  String get wallpaperSampleStatus => 'Just now';

  @override
  String get wallpaperSampleQuestion => 'Is Saturday a good day for the beach?';

  @override
  String get wallpaperSampleAnswer =>
      'Yes. Saturday afternoon is sunny with a light breeze and waves under half a metre, the best day this week.';

  @override
  String get wallpaperSampleNote => 'It cools down fast in the evening, so bring a light jacket.';

  @override
  String get wallpaperSampleTool => 'Checked 3 weather sources';

  @override
  String get searchKwWallpaper =>
      'background,background image,chat background,custom background,backdrop,blur,photo,animated,gif,live wallpaper,video wallpaper,mp4,wallpaper sound';

  @override
  String get webTitle => 'DSH Web';

  @override
  String get webSshAppOnly => 'SSH tunnel links only open in the app';

  @override
  String get webRelayUnavailable => 'DSH Web isn’t available through DSH Remote. Open it on that computer.';

  @override
  String get webSshHost => 'SSH host';

  @override
  String get webLocalAppOnly => 'This phone’s link has a launch token and only opens in the app';

  @override
  String get webEngineStatus => 'Engine status';

  @override
  String get webEngineStarting => 'Starting engine';

  @override
  String get webEngineStartFailed => 'Couldn’t start the engine';

  @override
  String get webEngineNotRunning => 'Engine isn’t running';

  @override
  String get webEngineProblem => 'The engine ran into a problem';

  @override
  String get webStartingSoon => 'DSH Web will be ready in a moment';

  @override
  String get webStartToOpen => 'Start this phone’s engine to open DSH Web';

  @override
  String get webRestart => 'Restart';

  @override
  String get webStartEngine => 'Start engine';

  @override
  String get webSwitchToWeb => 'Switch to Web';

  @override
  String get webNativeFeatures => 'Native features';

  @override
  String get webSwitchToNative => 'Switch to native';

  @override
  String get webAppSettings => 'App settings';

  @override
  String get webSwitchHost => 'Switch host';

  @override
  String get webAttachmentTooLarge => 'Attachment is too large for DSH Web';

  @override
  String get webTextCopied => 'Text copied. Paste it into the input box.';

  @override
  String get webAttachmentFailed => 'Couldn’t add attachments to DSH Web';

  @override
  String get webHostUnavailable => 'DSH Web isn’t available on this host';

  @override
  String get webChatGone => 'This chat is gone';

  @override
  String get webPageClosed => 'Page closed';

  @override
  String get webChatsWorkspaces => 'Chats and workspaces';

  @override
  String get webRefresh => 'Refresh';

  @override
  String get webOpenInBrowser => 'Open in browser';

  @override
  String get webBrowserUnavailable => 'Can’t open in browser';

  @override
  String get webReopen => 'Reopen';

  @override
  String get webPageNotOpened => 'Couldn’t open the page';

  @override
  String get webCheckConnection => 'Check your network or engine status and try again';

  @override
  String get webTargetSessionMissing => 'Couldn’t find this chat in DSH Web. You’re on the home page.';

  @override
  String get webTargetNotLoaded => 'DSH Web hasn’t finished loading';

  @override
  String get webTargetSettingsMissing => 'Couldn’t find these settings. You may need to sign in or enable the plugin.';

  @override
  String get webTargetPluginMissing => 'Couldn’t find this plugin. It may be missing from this profile.';

  @override
  String get webTargetSidebarFailed => 'Couldn’t open the sidebar. Open this chat in DSH Web and try again.';

  @override
  String get webTargetCordisMissing => 'Couldn’t find the Cordis panel. The plugin may have been removed.';

  @override
  String get webTargetNewChatFailed => 'Couldn’t start a chat. You’re on the DSH Web home page.';

  @override
  String get webTargetPageFailed => 'Couldn’t open this page. You’re on the DSH Web home page.';

  @override
  String webConnectHostFirst(String name) {
    return 'Connect to “$name” to open DSH Web';
  }

  @override
  String get webTargetTabMissing => 'Couldn’t find this tab. Its plugin may be off.';

  @override
  String get workspaceRecoveryTitle => 'Workspace index recovery';

  @override
  String get workspaceRecoveryEnable => 'Use a recovery workspace index';

  @override
  String get workspaceRecoveryDisable => 'Use the original index again';

  @override
  String get workspaceRecoveryHint =>
      'Local only: switch to a separate recovery index if the main workspace index breaks.';

  @override
  String get workspaceRecoveryActive => 'Using the recovery index (both original and recovery indexes are kept).';

  @override
  String get workspaceRecoveryWorking => 'Working…';

  @override
  String get workspaceRecoveryEnableBody =>
      'Restarts the local engine on a separate recovery index. Your original index, chats, plugins, and credentials stay untouched.\n\nFirst run rebuilds the list from existing folders: old names, order, and archives aren’t carried over, and empty or missing folders may not appear. Local groups and pins are kept.\n\nNote: this works around the fault without repairing the original index.';

  @override
  String get workspaceRecoveryDisableBody =>
      'Restarts the local engine on the original index; the earlier fault may return.\n\nThe recovery index and chats created during recovery are kept, but the two indexes don’t sync. New chats may not appear in the original index; you can switch back anytime.';

  @override
  String get workspaceRecoveryEnableStart => 'Enable and restart';

  @override
  String get workspaceRecoveryDisableStart => 'Use original and restart';

  @override
  String get workspaceRecoveryUnavailable =>
      'Index recovery isn’t supported in this version. Check the local engine or update the app.';

  @override
  String get workspaceRecoveryRestartIncomplete =>
      'Mode switched, but the engine hasn’t finished stopping yet. Wait for it to stop, then start it again.';

  @override
  String get workspaceRecoverySaveFailed =>
      'Couldn’t save index mode; engine wasn’t restarted. Check engine status and logs.';

  @override
  String get workspaceRecoveryFailed =>
      'Operation didn’t finish. Check engine status and logs; this page reflects the active mode.';
}
