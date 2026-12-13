# Rebuilds the club table in SportTeams.kt from live league team lists.
# Usage: .\scripts\clubs.ps1        (writes the table, then rebuild with build.ps1)
#        .\scripts\clubs.ps1 -DryRun (prints the counts, writes nothing)
#
# Where the names come from:
#   - ESPN public team pages, one per league the app reads scores from:
#       https://site.api.espn.com/apis/site/v2/sports/<sport>/<league>/teams
#   - Super Rugby Pacific and Premiership Rugby are in SportsFeed and are also
#     kept here as a fallback if they are ever removed from the feed list.
#   - The NRL and AFL pages name clubs by nickname only ("Broncos"), so the
#     full names are added by hand here. Rugby union guides print both short
#     and long names, and ESPN has no cricket club lists, so those are added
#     by hand as well.
#
# Nothing is downloaded at runtime: this script writes Kotlin source, and the
# app reads the table from its own code.

param(
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$root = Split-Path $PSScriptRoot -Parent
$dataDir = Join-Path $root "app\src\main\java\com\aussie\tv\data"
$feedSource = Join-Path $dataDir "SportsFeed.kt"
$target = Join-Path $dataDir "SportTeams.kt"
$marker = "    private val RAW: List<String> = listOf("

# ---------------------------------------------------------------- league feeds

$feeds = [ordered]@{}
$pattern = '"([a-z0-9-]+)" to "([a-z0-9.\-_/]+)"'
foreach ($m in [regex]::Matches((Get-Content -Raw $feedSource), $pattern)) {
    $feeds[$m.Groups[1].Value] = $m.Groups[2].Value
}
# Rugby union: the guide lists these, the scoreboard does not read them yet.
$feeds["super-rugby"] = "rugby/242041"
$feeds["premiership-rugby"] = "rugby/267979"

# ---------------------------------------------------------------- name add-ons

# The NRL page names clubs by nickname; the full name is what guides print.
$nrlFull = @{
    "Broncos"     = "Brisbane Broncos"
    "Bulldogs"    = "Canterbury-Bankstown Bulldogs"
    "Cowboys"     = "North Queensland Cowboys"
    "Dolphins"    = "Dolphins"
    "Dragons"     = "St George Illawarra Dragons"
    "Eels"        = "Parramatta Eels"
    "Knights"     = "Newcastle Knights"
    "Panthers"    = "Penrith Panthers"
    "Rabbitohs"   = "South Sydney Rabbitohs"
    "Raiders"     = "Canberra Raiders"
    "Roosters"    = "Sydney Roosters"
    "Sea Eagles"  = "Manly Warringah Sea Eagles"
    "Sharks"      = "Cronulla-Sutherland Sharks"
    "Storm"       = "Melbourne Storm"
    "Titans"      = "Gold Coast Titans"
    "Warriors"    = "New Zealand Warriors"
    "Wests Tigers" = "Wests Tigers"
}
$originFull = @{
    "New South Wales" = "New South Wales Blues"
    "Queensland"      = "Queensland Maroons"
}
$nrlCities = @("brisbane", "canberra", "newcastle", "parramatta", "penrith",
    "melbourne", "sydney", "cronulla", "manly")

# AFL clubs are listed by city; the nickname is the short form.
$aflNick = @{
    "Adelaide Crows"   = @("Crows")
    "Brisbane Lions"   = @("Lions")
    "Carlton"          = @("Blues")
    "Collingwood"      = @("Magpies")
    "Essendon"         = @("Bombers")
    "Fremantle"        = @("Dockers")
    "GWS GIANTS"       = @("Giants", "GWS")
    "Geelong Cats"     = @("Cats", "Geelong")
    "Gold Coast SUNS"  = @("Suns", "Gold Coast")
    "Hawthorn"         = @("Hawks")
    "Melbourne"        = @("Demons")
    "North Melbourne"  = @("Kangaroos")
    "Port Adelaide"    = @("Power")
    "Richmond"         = @("Tigers")
    "St Kilda"         = @("Saints")
    "Sydney Swans"     = @("Swans")
    "West Coast Eagles" = @("Eagles", "West Coast")
    "Western Bulldogs" = @("Bulldogs")
}

# Rugby union: the feed gives one name, guides print the other.
$rugbyAlias = @{
    "super-rugby" = @{
        "Blues"                 = @("Auckland Blues")
        "Brumbies"              = @("ACT Brumbies")
        "Chiefs"                = @("Waikato Chiefs")
        "Crusaders"             = @("Canterbury Crusaders")
        "Fijian Drua"           = @("Drua")
        "Highlanders"           = @("Otago Highlanders")
        "Hurricanes"            = @("Wellington Hurricanes")
        "Melbourne Rebels"      = @("Rebels")
        "New South Wales Waratahs" = @("Waratahs", "NSW Waratahs")
        "Queensland Reds"       = @("Reds", "Queensland Reds")
        "Western Force"         = @("Force")
    }
    "premiership-rugby" = @{
        "Bath Rugby"        = @("Bath")
        "Bristol Rugby"     = @("Bristol", "Bristol Bears")
        "Exeter Chiefs"     = @("Exeter")
        "Gloucester Rugby"  = @("Gloucester")
        "Harlequins"        = @("Quins")
        "Leicester Tigers"  = @("Leicester")
        "Newcastle Falcons" = @("Newcastle")
        "Northampton Saints" = @("Northampton", "Saints")
        "Sale Sharks"       = @("Sale")
        "Saracens"          = @("Sarries")
    }
}

# Cricket clubs: ESPN publishes no team list for these leagues.
$cricket = @{
    "ipl" = @(
        @("Chennai Super Kings", @("Super Kings")),
        @("Delhi Capitals", @("Capitals")),
        @("Gujarat Titans", @("Gujarat Titans")),
        @("Kolkata Knight Riders", @("Knight Riders")),
        @("Lucknow Super Giants", @("Super Giants")),
        @("Mumbai Indians", @("Indians")),
        @("Punjab Kings", @("Kings")),
        @("Rajasthan Royals", @("Royals")),
        @("Royal Challengers Bengaluru", @("Royal Challengers Bangalore", "Bangalore")),
        @("Sunrisers Hyderabad", @("Sunrisers"))
    )
    "bbl" = @(
        @("Adelaide Strikers", @("Strikers")),
        @("Brisbane Heat", @("Heat")),
        @("Hobart Hurricanes", @("Hurricanes")),
        @("Melbourne Renegades", @("Renegades")),
        @("Melbourne Stars", @("Stars")),
        @("Perth Scorchers", @("Scorchers")),
        @("Sydney Sixers", @("Sixers")),
        @("Sydney Thunder", @("Thunder"))
    )
    "wbbl" = @(
        @("Adelaide Strikers Women", @("Strikers")),
        @("Brisbane Heat Women", @("Heat")),
        @("Hobart Hurricanes Women", @("Hurricanes")),
        @("Melbourne Renegades Women", @("Renegades")),
        @("Melbourne Stars Women", @("Stars")),
        @("Perth Scorchers Women", @("Scorchers")),
        @("Sydney Sixers Women", @("Sixers")),
        @("Sydney Thunder Women", @("Thunder"))
    )
    "the-hundred" = @(
        @("Birmingham Phoenix", @("Phoenix")),
        @("London Spirit", @("Spirit")),
        @("Manchester Originals", @("Originals")),
        @("Northern Superchargers", @("Superchargers")),
        @("Oval Invincibles", @("Invincibles")),
        @("Southern Brave", @("Brave")),
        @("Trent Rockets", @("Rockets")),
        @("Welsh Fire", @("Fire"))
    )
    "sa20" = @(
        @("Durban's Super Giants", @("Super Giants", "Durban")),
        @("Joburg Super Kings", @("Super Kings", "Joburg", "Johannesburg")),
        @("MI Cape Town", @("Cape Town")),
        @("Paarl Royals", @("Paarl")),
        @("Pretoria Capitals", @("Pretoria")),
        @("Sunrisers Eastern Cape", @("Sunrisers", "Eastern Cape"))
    )
    "ilt20" = @(
        @("Abu Dhabi Knight Riders", @("Knight Riders")),
        @("Desert Vipers", @("Vipers")),
        @("Dubai Capitals", @("Capitals")),
        @("Gulf Giants", @("Giants")),
        @("MI Emirates", @("Emirates")),
        @("Sharjah Warriorz", @("Warriorz", "Sharjah"))
    )
    "psl" = @(
        @("Islamabad United", @("Islamabad")),
        @("Karachi Kings", @("Karachi")),
        @("Lahore Qalandars", @("Lahore")),
        @("Multan Sultans", @("Multan")),
        @("Peshawar Zalmi", @("Peshawar")),
        @("Quetta Gladiators", @("Quetta"))
    )
    "cricket-world-cup" = @(
        @("Australia", @("Australia")),
        @("England", @("England")),
        @("India", @("India")),
        @("New Zealand", @("New Zealand")),
        @("Pakistan", @("Pakistan")),
        @("South Africa", @("South Africa")),
        @("Sri Lanka", @("Sri Lanka")),
        @("West Indies", @("West Indies")),
        @("Bangladesh", @("Bangladesh")),
        @("Afghanistan", @("Afghanistan")),
        @("Ireland", @("Ireland")),
        @("Zimbabwe", @("Zimbabwe")),
        @("Netherlands", @("Netherlands")),
        @("Scotland", @("Scotland")),
        @("Namibia", @("Namibia"))
    )
    "t20-world-cup" = @(
        @("Australia", @("Australia")),
        @("England", @("England")),
        @("India", @("India")),
        @("New Zealand", @("New Zealand")),
        @("Pakistan", @("Pakistan")),
        @("South Africa", @("South Africa")),
        @("Sri Lanka", @("Sri Lanka")),
        @("West Indies", @("West Indies")),
        @("Bangladesh", @("Bangladesh")),
        @("Afghanistan", @("Afghanistan")),
        @("Ireland", @("Ireland")),
        @("Zimbabwe", @("Zimbabwe")),
        @("Netherlands", @("Netherlands")),
        @("Scotland", @("Scotland")),
        @("Namibia", @("Namibia")),
        @("USA", @("USA", "United States")),
        @("Canada", @("Canada")),
        @("Nepal", @("Nepal")),
        @("Oman", @("Oman")),
        @("Papua New Guinea", @("Papua New Guinea")),
        @("Uganda", @("Uganda"))
    )
    "ashes" = @(
        @("Australia", @("Australia")),
        @("England", @("England"))
    )
    "test-cricket" = @(
        @("Australia", @("Australia")),
        @("England", @("England")),
        @("India", @("India")),
        @("New Zealand", @("New Zealand")),
        @("Pakistan", @("Pakistan")),
        @("South Africa", @("South Africa")),
        @("Sri Lanka", @("Sri Lanka")),
        @("West Indies", @("West Indies")),
        @("Bangladesh", @("Bangladesh")),
        @("Zimbabwe", @("Zimbabwe")),
        @("Ireland", @("Ireland")),
        @("Afghanistan", @("Afghanistan"))
    )
}

# Manual club lists where ESPN has no usable team endpoint for our league key.
$manual = @{
    "aflw" = @(
        @("Adelaide Crows", @("Crows")),
        @("Brisbane Lions", @("Lions")),
        @("Carlton", @("Blues")),
        @("Collingwood", @("Magpies")),
        @("Essendon", @("Bombers")),
        @("Fremantle", @("Dockers")),
        @("GWS GIANTS", @("Giants", "GWS")),
        @("Geelong Cats", @("Cats", "Geelong")),
        @("Gold Coast SUNS", @("Suns", "Gold Coast")),
        @("Hawthorn", @("Hawks")),
        @("Melbourne", @("Demons")),
        @("North Melbourne", @("Kangaroos")),
        @("Port Adelaide", @("Power")),
        @("Richmond", @("Tigers")),
        @("St Kilda", @("Saints")),
        @("Sydney Swans", @("Swans")),
        @("West Coast Eagles", @("Eagles", "West Coast")),
        @("Western Bulldogs", @("Bulldogs"))
    )
    "nrlw" = @(
        @("Brisbane Broncos", @("Broncos", "Brisbane")),
        @("Canberra Raiders", @("Raiders", "Canberra")),
        @("Canterbury-Bankstown Bulldogs", @("Bulldogs")),
        @("Cronulla-Sutherland Sharks", @("Sharks")),
        @("Gold Coast Titans", @("Titans")),
        @("Newcastle Knights", @("Knights", "Newcastle")),
        @("New Zealand Warriors", @("Warriors")),
        @("North Queensland Cowboys", @("Cowboys")),
        @("Parramatta Eels", @("Eels", "Parramatta")),
        @("St George Illawarra Dragons", @("Dragons")),
        @("Sydney Roosters", @("Roosters")),
        @("Wests Tigers", @("Tigers"))
    )
    "super-league" = @(
        @("Castleford Tigers", @("Castleford")),
        @("Catalans Dragons", @("Catalans")),
        @("Huddersfield Giants", @("Huddersfield")),
        @("Hull FC", @("Hull FC")),
        @("Hull Kingston Rovers", @("Hull KR", "Hull Kingston Rovers")),
        @("Leeds Rhinos", @("Leeds")),
        @("Leigh Leopards", @("Leigh")),
        @("Salford Red Devils", @("Salford")),
        @("St Helens", @("St Helens", "Saints")),
        @("Wakefield Trinity", @("Wakefield")),
        @("Warrington Wolves", @("Warrington")),
        @("Wigan Warriors", @("Wigan"))
    )
    "super-netball" = @(
        @("Adelaide Thunderbirds", @("Thunderbirds")),
        @("Giants Netball", @("Giants")),
        @("Melbourne Mavericks", @("Mavericks")),
        @("Melbourne Vixens", @("Vixens")),
        @("NSW Swifts", @("Swifts")),
        @("Queensland Firebirds", @("Firebirds")),
        @("Sunshine Coast Lightning", @("Lightning")),
        @("West Coast Fever", @("Fever"))
    )
    "autumn-nations" = @(
        @("Australia", @("Wallabies")),
        @("England", @("England")),
        @("France", @("France")),
        @("Ireland", @("Ireland")),
        @("Italy", @("Italy")),
        @("New Zealand", @("All Blacks")),
        @("Scotland", @("Scotland")),
        @("South Africa", @("Springboks")),
        @("Wales", @("Wales")),
        @("Argentina", @("Pumas")),
        @("Fiji", @("Fiji")),
        @("Japan", @("Japan")),
        @("Georgia", @("Georgia")),
        @("Samoa", @("Samoa")),
        @("Tonga", @("Tonga"))
    )
    "challenge-cup" = @(
        @("Castleford Tigers", @("Castleford")),
        @("Catalans Dragons", @("Catalans")),
        @("Huddersfield Giants", @("Huddersfield")),
        @("Hull FC", @("Hull FC")),
        @("Hull Kingston Rovers", @("Hull KR", "Hull Kingston Rovers")),
        @("Leeds Rhinos", @("Leeds")),
        @("Leigh Leopards", @("Leigh")),
        @("Salford Red Devils", @("Salford")),
        @("St Helens", @("St Helens", "Saints")),
        @("Wakefield Trinity", @("Wakefield")),
        @("Warrington Wolves", @("Warrington")),
        @("Wigan Warriors", @("Wigan"))
    )
    "sheffield-shield" = @(
        @("New South Wales", @("NSW Blues", "NSW")),
        @("Victoria", @("Victorian Bushrangers", "VIC")),
        @("Queensland", @("Queensland Bulls", "QLD")),
        @("South Australia", @("South Australian Redbacks", "SA")),
        @("Western Australia", @("Western Warriors", "WA")),
        @("Tasmania", @("Tasmanian Tigers", "TAS"))
    )
    "county-championship" = @(
        @("Derbyshire", @("Derbyshire")),
        @("Durham", @("Durham")),
        @("Essex", @("Essex")),
        @("Glamorgan", @("Glamorgan")),
        @("Gloucestershire", @("Gloucestershire")),
        @("Hampshire", @("Hampshire")),
        @("Kent", @("Kent")),
        @("Lancashire", @("Lancashire")),
        @("Leicestershire", @("Leicestershire")),
        @("Middlesex", @("Middlesex")),
        @("Northamptonshire", @("Northamptonshire", "Northants")),
        @("Nottinghamshire", @("Nottinghamshire", "Notts")),
        @("Somerset", @("Somerset")),
        @("Surrey", @("Surrey")),
        @("Sussex", @("Sussex")),
        @("Warwickshire", @("Warwickshire")),
        @("Worcestershire", @("Worcestershire")),
        @("Yorkshire", @("Yorkshire"))
    )
    "npb" = @(
        @("Chiba Lotte Marines", @("Lotte Marines", "Marines")),
        @("Chunichi Dragons", @("Dragons", "Chunichi")),
        @("Fukuoka SoftBank Hawks", @("SoftBank Hawks", "Hawks")),
        @("Hanshin Tigers", @("Tigers", "Hanshin")),
        @("Hiroshima Toyo Carp", @("Toyo Carp", "Carp")),
        @("Hokkaido Nippon-Ham Fighters", @("Nippon-Ham Fighters", "Fighters")),
        @("Orix Buffaloes", @("Buffaloes", "Orix")),
        @("Saitama Seibu Lions", @("Seibu Lions", "Lions")),
        @("Tohoku Rakuten Golden Eagles", @("Rakuten Golden Eagles", "Eagles")),
        @("Tokyo Yakult Swallows", @("Yakult Swallows", "Swallows")),
        @("Yokohama DeNA BayStars", @("DeNA BayStars", "BayStars")),
        @("Yomiuri Giants", @("Giants", "Yomiuri"))
    )
    "kbo" = @(
        @("Doosan Bears", @("Bears", "Doosan")),
        @("Hanwha Eagles", @("Eagles", "Hanwha")),
        @("Kia Tigers", @("Tigers", "Kia")),
        @("Kiwoom Heroes", @("Heroes", "Kiwoom")),
        @("KT Wiz", @("Wiz", "KT")),
        @("LG Twins", @("Twins", "LG")),
        @("Lotte Giants", @("Giants", "Lotte")),
        @("NC Dinos", @("Dinos", "NC")),
        @("Samsung Lions", @("Lions", "Samsung")),
        @("SSG Landers", @("Landers", "SSG"))
    )
    "k-league" = @(
        @("Daegu FC", @("Daegu")),
        @("Daejeon Hana Citizen", @("Daejeon", "Daejeon Hana")),
        @("FC Anyang", @("Anyang")),
        @("FC Seoul", @("Seoul")),
        @("Gangwon FC", @("Gangwon")),
        @("Gimcheon Sangmu FC", @("Gimcheon", "Gimcheon Sangmu")),
        @("Gwangju FC", @("Gwangju")),
        @("Jeju SK FC", @("Jeju", "Jeju United")),
        @("Jeonbuk Hyundai Motors", @("Jeonbuk", "Jeonbuk Motors")),
        @("Pohang Steelers", @("Pohang")),
        @("Suwon FC", @("Suwon FC")),
        @("Ulsan HD FC", @("Ulsan", "Ulsan HD", "Ulsan Hyundai"))
    )
    "iihf" = @(
        @("Canada", @("Canada")),
        @("United States", @("USA", "United States")),
        @("Sweden", @("Sweden")),
        @("Finland", @("Finland")),
        @("Czechia", @("Czechia", "Czech Republic")),
        @("Switzerland", @("Switzerland")),
        @("Germany", @("Germany")),
        @("Slovakia", @("Slovakia")),
        @("Latvia", @("Latvia")),
        @("Denmark", @("Denmark")),
        @("Norway", @("Norway")),
        @("Austria", @("Austria")),
        @("France", @("France")),
        @("Great Britain", @("Great Britain")),
        @("Kazakhstan", @("Kazakhstan")),
        @("Slovenia", @("Slovenia"))
    )
    "eurobasket" = @(
        @("Belgium", @("Belgium")),
        @("Bosnia and Herzegovina", @("Bosnia and Herzegovina", "Bosnia")),
        @("Croatia", @("Croatia")),
        @("Czechia", @("Czechia", "Czech Republic")),
        @("Estonia", @("Estonia")),
        @("Finland", @("Finland")),
        @("France", @("France")),
        @("Georgia", @("Georgia")),
        @("Germany", @("Germany")),
        @("Great Britain", @("Great Britain")),
        @("Greece", @("Greece")),
        @("Iceland", @("Iceland")),
        @("Israel", @("Israel")),
        @("Italy", @("Italy")),
        @("Latvia", @("Latvia")),
        @("Lithuania", @("Lithuania")),
        @("Montenegro", @("Montenegro")),
        @("Poland", @("Poland")),
        @("Portugal", @("Portugal")),
        @("Serbia", @("Serbia")),
        @("Slovenia", @("Slovenia")),
        @("Spain", @("Spain")),
        @("Sweden", @("Sweden")),
        @("Turkey", @("Turkey", "Turkiye"))
    )
    "vnl" = @(
        @("Argentina", @("Argentina")),
        @("Brazil", @("Brazil")),
        @("Bulgaria", @("Bulgaria")),
        @("Canada", @("Canada")),
        @("China", @("China")),
        @("Cuba", @("Cuba")),
        @("France", @("France")),
        @("Germany", @("Germany")),
        @("Iran", @("Iran")),
        @("Italy", @("Italy")),
        @("Japan", @("Japan")),
        @("Netherlands", @("Netherlands")),
        @("Poland", @("Poland")),
        @("Serbia", @("Serbia")),
        @("Slovenia", @("Slovenia")),
        @("Turkey", @("Turkey", "Turkiye")),
        @("USA", @("USA", "United States"))
    )
}

# Single words that name a club type more than a club.
$generic = @("city", "united", "rovers", "athletic", "town", "county",
    "wanderers", "albion", "forest", "palace", "argyle", "orient", "sporting",
    "olympic", "university", "college", "club", "fc", "sc", "ac")

# ---------------------------------------------------------------- helpers

# A guide title and an alias are cut the same way: lowercase, no accents,
# no punctuation.
# Ordinal sort: the same order on every machine, whatever the system culture.
function Sort-Ordinal([string[]]$items) {
    $list = New-Object System.Collections.Generic.List[string]
    foreach ($item in $items) { $list.Add($item) }
    $list.Sort([StringComparer]::Ordinal)
    return $list
}

function ConvertTo-ClubKey([string]$text) {
    if ($null -eq $text) { return "" }
    $value = $text.ToLowerInvariant()
    $value = $value.Replace([char]0x00DF, "ss").Replace([char]0x00F8, "o").Replace([char]0x00E6, "ae").Replace([char]0x0142, "l").Replace([char]0x0111, "d")
    $value = $value.Normalize([Text.NormalizationForm]::FormD)
    $value = [regex]::Replace($value, "\p{Mn}", "")
    $value = $value -replace "&", " and "
    return ([regex]::Replace($value, "[^a-z0-9]+", " ")).Trim()
}

$rows = New-Object System.Collections.Generic.List[string]
$seen = @{}

function Add-Club([string]$league, [string]$name, [string[]]$aliases) {
    $full = ConvertTo-ClubKey $name
    $keep = New-Object System.Collections.Generic.List[string]
    foreach ($raw in $aliases) {
        $alias = ConvertTo-ClubKey $raw
        if ($alias.Length -lt 4) { continue }
        if (-not $alias.Contains(" ") -and $script:generic -contains $alias) { continue }
        if ($keep.Contains($alias)) { continue }
        $keep.Add($alias)
    }
    $all = New-Object System.Collections.Generic.List[string]
    $all.Add($full)
    foreach ($alias in $keep) {
        if ($alias -ne $full) { $all.Add($alias) }
    }
    $key = "$league|$name"
    if ($script:seen.ContainsKey($key)) { return }
    $script:seen[$key] = $true
    $script:rows.Add("$league|$name|" + ($all -join ";"))
}

# ---------------------------------------------------------------- collect

$failed = New-Object System.Collections.Generic.List[string]
$leagueCount = 0

foreach ($key in $feeds.Keys) {
    $url = "https://site.api.espn.com/apis/site/v2/sports/$($feeds[$key])/teams"
    try {
        # Read the bytes as UTF-8: Windows PowerShell otherwise decodes a page
        # with no charset as Latin-1 and "Atlético" arrives as "AtlÃ©tico".
        $response = Invoke-WebRequest -Uri $url -TimeoutSec 25 -UseBasicParsing
        $text = [Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray())
        $json = $text | ConvertFrom-Json
    } catch {
        $failed.Add("$key ($($_.Exception.Message))")
        continue
    }
    $teams = New-Object System.Collections.Generic.List[object]
    foreach ($league in $json.sports[0].leagues) {
        foreach ($entry in $league.teams) {
            $team = $entry.team
            if (-not $team.displayName) { continue }
            $teams.Add([pscustomobject]@{
                display = $team.displayName
                short   = "$($team.shortDisplayName)"
                name    = "$($team.name)"
                loc     = "$($team.location)"
            })
        }
    }
    if ($teams.Count -eq 0) {
        $failed.Add("$key (no teams)")
        continue
    }
    $leagueCount++

    foreach ($team in $teams) {
        $name = $team.display
        $aliases = New-Object System.Collections.Generic.List[string]
        $aliases.Add($team.display)
        $aliases.Add($team.short)
        $aliases.Add($team.loc)

        if ($key -eq "nrl") {
            if ($originFull.ContainsKey($name)) {
                Add-Club "state-of-origin" $originFull[$name] @($name, $originFull[$name])
                continue
            }
            if (-not $nrlFull.ContainsKey($name)) { continue }
            $name = $nrlFull[$name]
            $words = $name.Split(" ")
            foreach ($word in $words[0..($words.Count - 2)]) {
                if ($nrlCities -contains $word.ToLowerInvariant()) { $aliases.Add($word) }
            }
        }
        if ($key -eq "afl") {
            if ($aflNick.ContainsKey($name)) {
                foreach ($nick in $aflNick[$name]) { $aliases.Add($nick) }
            }
            if ($name -eq "GWS GIANTS") { $aliases.Add("GWS Giants") }
            if ($name -eq "Gold Coast SUNS") { $aliases.Add("Gold Coast Suns") }
        }
        if ($rugbyAlias.ContainsKey($key) -and $rugbyAlias[$key].ContainsKey($name)) {
            foreach ($alias in $rugbyAlias[$key][$name]) { $aliases.Add($alias) }
        }
        Add-Club $key $name $aliases
    }
}

foreach ($league in $cricket.Keys) {
    foreach ($club in $cricket[$league]) {
        $aliases = New-Object System.Collections.Generic.List[string]
        $aliases.Add($club[0])
        foreach ($alias in $club[1]) { $aliases.Add($alias) }
        Add-Club $league $club[0] $aliases
    }
}

foreach ($league in $manual.Keys) {
    foreach ($club in $manual[$league]) {
        $aliases = New-Object System.Collections.Generic.List[string]
        $aliases.Add($club[0])
        foreach ($alias in $club[1]) { $aliases.Add($alias) }
        Add-Club $league $club[0] $aliases
    }
}

$leagueCount = ($rows | ForEach-Object { $_.Split("|")[0] } | Sort-Object -Unique).Count
Write-Host "clubs: $($rows.Count) in $leagueCount leagues"
if ($failed.Count -gt 0) {
    Write-Host "skipped feeds: $($failed -join ', ')"
}

# ---------------------------------------------------------------- write

$chunks = New-Object System.Collections.Generic.List[string]
$leagueNames = Sort-Ordinal @($rows | ForEach-Object { $_.Split("|")[0] } | Select-Object -Unique)
foreach ($league in $leagueNames) {
    $leagueRows = $rows | Where-Object { $_.StartsWith("$league|") }
    $body = (Sort-Ordinal @($leagueRows)) -join "`n"
    $body = ($body -split "`n" | ForEach-Object { "            $_" }) -join "`n"
    $chunks.Add("        `"`"`"`n$body`n        `"`"`".trimIndent(),")
}

$source = [IO.File]::ReadAllText($target)
$at = $source.IndexOf($marker)
if ($at -lt 0) { throw "The club table marker is missing from $target" }
$output = $source.Substring(0, $at) + $marker + "`n" + ($chunks -join "`n") + "`n    )`n}`n"

if ($DryRun) {
    Write-Host "dry run: $target not written"
    return
}
[IO.File]::WriteAllText($target, $output, (New-Object Text.UTF8Encoding($false)))
Write-Host "wrote $target"
