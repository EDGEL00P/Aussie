import sys
path = r'app/src/main/java/com/aussie/tv/ui/PlayerScreen.kt'
text = open(path, encoding='utf-8').read()
old = """private enum class PlayerPanel { None, Info, Skip, Tracks, Stats, Sleep }
private enum class SkipEdit { MalId, Episode, Intro, Outro }
private enum class TrackTab { Audio, Subtitles }"""
new = """private enum class PlayerPanel { None, Info, Skip, Tracks, Stats, Sleep, Speed, More }
private enum class SkipEdit { MalId, Episode, Intro, Outro }
private enum class TrackTab { Audio, Subtitles }

private data class SpeedOption(val label: String, val value: Float)
private val SPEEDS = listOf(
    SpeedOption("0.5×", 0.5f),
    SpeedOption("0.75×", 0.75f),
    SpeedOption("1×", 1f),
    SpeedOption("1.25×", 1.25f),
    SpeedOption("1.5×", 1.5f),
    SpeedOption("2×", 2f),
)"""
assert old in text, 'not found'
open(path,'w',encoding='utf-8',newline='\n').write(text.replace(old,new))
print('ok')
