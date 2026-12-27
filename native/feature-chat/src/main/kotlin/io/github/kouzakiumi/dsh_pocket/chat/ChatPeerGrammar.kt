package io.github.kouzakiumi.dsh_pocket.chat

/** The host's English wire templates from 2.3.25 dsh_client/src/peer_message.dart.
 * Only the enclosing UI is localized. Use possessive repetition for whole-line lists
 * so large task histories don't recurse through the JVM regex stack. */
internal object PeerGrammar {
    val sessionLostPrefix = Regex(
        """^The session you worked in here could not be opened again: this one is new\. Of the room you know what follows, and what is in its folder\.\n\n""",
    )
    val trailingNews = Regex(
        """(?:^|\n\n)(?:Said in room/(?<roomA>[^/\s]+) since you last looked:|Since you last looked in room/(?<roomB>[^/\s]+):)\n(?<lines>(?:- [^\n]*(?:\n|$))++)\s*$""",
    )
    val stillOpen = Regex("""(?:^|\n\n)Still open: a\d+ \([^\n]+\)\.\s*$""")
    val viewHeader = Regex(
        """(?:^|\n\n)room/(?<roomId>[^/\s]+) "(?<title>[^"\n]*)"(?:, in [^\n]+)?\. You are (?<me>[^\n]+?)\. Also here: (?<others>[^\n]+?)\.(?: The names in quotes are what the person calls each of you\.)?(?: Who is on another device has its own files: put what they need of yours into your words\.)?\n(?=(?:Tasks:|No tasks yet\.))""",
    )
    val seatName = Regex("([A-Za-z0-9_-]+)\\s+\"([^\"\\n]+)\"")
    val taskLine = Regex("""^- (?<id>t[A-Za-z0-9]+) "(?<title>[^\n]*?)": (?<status>.*)$""")
    val readAllHint = Regex("""\s*\[all of it: read room/[^\]]+\]\s*$""")
    val omittedNews = Regex("""^\((\d+) before these are not shown: read room/[^)]+\)$""")
    val newsItem = Regex("""^(?<who>the person|[^:\s]+)(?: to (?<to>[^:]+))?: (?<body>.*)$""")
    val newsWithFiles = Regex("""\s*\(with ([^)]+)\)\s*$""")
    val peerStart = Regex(
        """^(?:(?<ask>a\d+) from (?<asker>.+?), another agent working for the same person:\n\n|A note from (?<noter>.+?):\n|(?<answerer>.+?) (?:answered (?<answered>a\d+):\n\n|(?:ended its turn without answering|was stopped before it could answer) (?<missed>a\d+)\.|could not answer (?<failed>a\d+): ))""", RegexOption.MULTILINE,
    )
    val peerLeadLine = Regex(
        """^(?:While you wait, you are asked:|You have not answered this yet:|You can answer it now:|Meanwhile, for a\d+, which you had put aside:)\s*$""",
    )
    val peerAskTrailer = Regex(
        """\n\n(?:What you say last in this turn goes back as the answer[.;][^\n]*|Answer with send\(reply_to: "a\d+"\) before you go on\.[^\n]*|To reply, call send\([^\n]*)\s*$""",
    )
    val peerCut = Regex("""\n\n… \(cut; read\(from: "a\d+"\) gives all (\d+) characters\)\s*$""")
    val knownAddress = Regex("""^(?:dsh|claude|codex|acp:[^/\s@]+|room/[^/\s]+/[^/\s@]+)(?:/[^\s@]+)?(?:@\S+)?$""")
    val roomSayToYou = Regex("""^The person says to you in room/(?<roomId>[^/\s]+):\n\n""")
    val roomPeerSayToYou = Regex("""^(?<who>[A-Za-z0-9_-]+) says to you in room/(?<roomId>[^/\s]+):\n\n""")
    val roomSayToAll = Regex("""^The person says to everybody in room/(?<roomId>[^/\s]+):\n\n""")
    val roomSayYouTail = Regex("""\n\nWhat you say last goes back to the person\.\s*$""")
    val roomPeerSayTail = Regex("""\n\nIf it needs an answer, reply in room/[^/\s]+ or send to room/[^/\s]+/[^;\s]+; otherwise say only PASS\.\s*$""")
    val roomSayAllTail = Regex(
        """\n\nIf it is for you, act on it, and what you say last goes back to the person\. If it is not, say only PASS\.\s*$""",
    )
    val roomFilesNote = Regex(
        """\n\nFiles that came with it:\n(?<lines>(?:- [^\n]+\n?)++)(?:Pictures are also attached as images, if you can see them\.)?\s*$""",
    )
    val roomFileLine = Regex("""^- (?<name>.+?) \((?<type>[^,]+), (?<size>\d+) bytes\): .+$""")
    val roomOpenHead = Regex("""^The person opened a room and wants this:\n\n""")
    val roomOpenTail = Regex("""\n\n(?:Start on it\.[^\n]*|\S+ works out its parts and puts them on the list\.[^\n]*)\s*$""")
    val roomEach = Regex("""^The person asks everybody in room/(?<roomId>[^/\s]+) the same, each on their own\.[^\n]*$""")
    val roomAssign = Regex("""^The person gives you (?<taskId>t[A-Za-z0-9]+) "(?<title>[^"\n]*)" in room/(?<roomId>[^/\s]+)\.[^\n]*$""")
    val roomAnswer = Regex(
        """^You asked the person about (?<taskId>t[A-Za-z0-9]+) "(?<title>[^"\n]*)": (?<question>[^\n]*)\nThe answer: (?<answer>[\s\S]*?)(?:\n\nGo on with it\.)?\s*$""",
    )
    val roomOtherTask = Regex(
        """^(?<taskId>t[A-Za-z0-9]+) "(?<title>[^"\n]*)" in room/(?<roomId>[^/\s]+) is (?<verb>done, by|now with) (?<who>\S+?)\.(?: Leave it as it is\.)?\s*$""",
    )
    val roomReminder = Regex(
        """^(?<refused>The person did not allow what you wanted to do\.[^\n]*? )?You still have (?<taskId>t[A-Za-z0-9]+) "(?<title>[^"\n]*)" in room/(?<roomId>[^/\s]+)\.[^\n]*$""",
    )
    val roomAutoAssign = Regex("""^Nobody took (?<taskId>t[A-Za-z0-9]+) "(?<title>[^"\n]*)" in room/(?<roomId>[^/\s]+), so it is yours:[^\n]*$""")
    val roomOffer = Regex("""^room/(?<roomId>[^/\s]+) has work nobody is doing: (?<taskId>t[A-Za-z0-9]+) "(?<title>[^"\n]*)"\.[^\n]*$""")
    val roomSynthHead = Regex("""^Everybody in room/(?<roomId>[^/\s]+) has an answer of their own:\n\n""")
    val roomSynthTail = Regex("""\n\nPut them together for the person:[^\n]*\s*$""")
    val roomFinalReview = Regex("""^Every task in room/(?<roomId>[^/\s]+) is done\.[^\n]*$""")
    val roomWakeTrigger = Regex(
        """^(?:The session you worked in here could not be opened again: |The person says to (?:you|everybody) in room/[^/\s]+:\n\n|[A-Za-z0-9_-]+ says to you in room/[^/\s]+:\n\n|The person opened a room and wants this:\n\n|The person asks everybody in room/[^/\s]+ the same, each on their own\.|The person gives you t[A-Za-z0-9]+ "[^"\n]*" in room/[^/\s]+\.|You asked the person about t[A-Za-z0-9]+ "[^"\n]*": |t[A-Za-z0-9]+ "[^"\n]*" in room/[^/\s]+ is (?:done, by|now with) \S+\.|(?:The person did not allow what you wanted to do\.[^\n]*? )?You still have t[A-Za-z0-9]+ "[^"\n]*" in room/[^/\s]+\.|Nobody took t[A-Za-z0-9]+ "[^"\n]*" in room/[^/\s]+, so it is yours:|room/[^/\s]+ has work nobody is doing: t[A-Za-z0-9]+ "[^"\n]*"\.|Everybody in room/[^/\s]+ has an answer of their own:\n\n|Every task in room/[^/\s]+ is done\.)""", RegexOption.MULTILINE,
    )
}
