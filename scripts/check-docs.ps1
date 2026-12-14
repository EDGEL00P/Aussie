# Fails when a doc links to a file that is missing, or that exists but is not in git.
# Run:  .\scripts\check-docs.ps1
# Hook: .githooks/pre-commit (enable once per clone: git config core.hooksPath .githooks)

$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root

$tracked = @{}
git ls-files --cached | ForEach-Object { $tracked[($_ -replace '\\', '/')] = $true }

# Group 1 is [text](path), which is relative to the doc. Group 2 is `path.md`, from the repo root.
$link = [regex]'\]\(([^)\s]+)\)|`([A-Za-z0-9_./-]+\.md)`'

$dead = New-Object System.Collections.Generic.List[string]
$docs = @($tracked.Keys | Where-Object { $_ -like '*.md' } | Sort-Object)

foreach ($doc in $docs) {
    $dir = Split-Path (Join-Path $root $doc)
    $lines = @(Get-Content -LiteralPath (Join-Path $root $doc))
    for ($i = 0; $i -lt $lines.Count; $i++) {
        foreach ($m in $link.Matches($lines[$i])) {
            $path = $m.Groups[1].Value
            $base = $dir
            if (-not $path) {
                $path = $m.Groups[2].Value
                $base = $root
            }
            $path = ($path -split '[#?]')[0]
            # A regex such as [?&/]expire[=/](\d+) has the shape of a link; a path has only these
            # characters, and a URL or a mailto target carries a colon, so both drop out here.
            if ($path.StartsWith('/') -or $path -notmatch '^[A-Za-z0-9_./-]+$') { continue }
            $full = [System.IO.Path]::GetFullPath((Join-Path $base $path))
            $rel = $full.Replace($root + [System.IO.Path]::DirectorySeparatorChar, '').Replace('\', '/')
            if (-not (Test-Path -LiteralPath $full -PathType Leaf)) {
                $dead.Add("$doc`:$($i + 1): missing $rel")
            } elseif (-not $tracked.ContainsKey($rel)) {
                $dead.Add("$doc`:$($i + 1): not in git $rel")
            }
        }
    }
}

if ($dead.Count -gt 0) {
    $dead | ForEach-Object { Write-Host "  $_" }
    Write-Host "Dead doc links: $($dead.Count)"
    exit 1
}
Write-Host "Doc links: $($docs.Count) files, 0 dead."
