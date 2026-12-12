# Libreria condivisa (Migrazione R35, Fase 6, D-R35-4 e D-R35-5; revisione della Wave 3, B1): nell'APK, il ricevitore dell'avviso di Pampa Store e i
# componenti spenti di serie, con la stessa regola di gradle\verify-release-manifest.gradle (`pampaAccountReceiverPolicy` con
# `verifyPampaAccountReceiver`, `disabledByDefault`):
#   - il ricevitore dell'avviso (`PampaAccountChangedReceiver` di engine-account) e' l'unico componente di una libreria ESPORTATO, e non sta in
#     `allowedExported`: si ammette solo come <receiver>, per nome (Test-PampaAccountReceiverName) e per forma (Test-PampaAccountReceiver);
#   - c'e' una volta sola; se e' esportato ha un solo intent-filter con la sola azione dell'avviso e niente categorie ne' dati;
#   - nessun altro componente ascolta quell'azione;
#   - ogni componente di `disabledByDefault` presente nell'APK e' spento (android:enabled="false").
# La usano tools\check.ps1 (passi "APK di release" e 7e) e tools\release\release.ps1 (Test-ReleaseApk); le prove sintetiche sono in
# tools\release\test-release.ps1. Si carica DOPO release-lib-launcher.ps1 (usa Read-LauncherFacts) e usa Invoke-Native di chi la carica.
# Solo ASCII, PowerShell 5.1.

# La mappa `'chiave' : 'valore'` della politica [Name] (es. pampaAccountReceiverPolicy) dal testo di gradle\verify-release-manifest.gradle.
function Get-ManifestPolicyMap([string]$GradleText, [string]$Name) {
  $block = [regex]::Match($GradleText, "(?ms)^[ \t]*$Name\s*:\s*\[(.*?)\n\s*\],")
  if (-not $block.Success) { throw "non trovo $Name in gradle\verify-release-manifest.gradle" }
  $map = [hashtable]::new([StringComparer]::Ordinal)
  foreach ($line in ($block.Groups[1].Value -split '\r?\n')) {
    $code = ($line -replace '//.*$', '').Trim()
    if (-not $code) { continue }
    $pair = [regex]::Match($code, "^'([^']+)'\s*:\s*'([^']*)'\s*,?$")
    if (-not $pair.Success) { throw "riga non valida in $Name in gradle\verify-release-manifest.gradle" }
    $map.Add($pair.Groups[1].Value, $pair.Groups[2].Value)
  }
  return $map
}

# L'elenco di nomi fra apici della politica [Name] (es. disabledByDefault) dal testo di gradle\verify-release-manifest.gradle.
function Get-ManifestPolicyNames([string]$GradleText, [string]$Name) {
  $block = [regex]::Match($GradleText, "(?ms)^[ \t]*$Name\s*:\s*\[(.*?)\n\s*\],")
  if (-not $block.Success) { throw "non trovo $Name in gradle\verify-release-manifest.gradle" }
  $values = @()
  foreach ($line in ($block.Groups[1].Value -split '\r?\n')) {
    $code = ($line -replace '//.*$', '').Trim()
    if (-not $code) { continue }
    if ($code -notmatch "^'[^']+'(?:\s*,\s*'[^']+')*\s*,?$") { throw "riga non valida in $Name in gradle\verify-release-manifest.gradle" }
    foreach ($m in [regex]::Matches($code, "'([^']+)'")) { $values += $m.Groups[1].Value }
  }
  return , $values
}

# La politica del ricevitore dell'avviso di Pampa Store: nome del ricevitore e azione. [Map] e' Get-ManifestPolicyMap della politica.
function ConvertTo-PampaAccountPolicy($Map) {
  foreach ($key in @("receiver", "action")) {
    if (-not $Map.ContainsKey($key) -or -not $Map[$key]) { throw "pampaAccountReceiverPolicy senza '$key' in gradle\verify-release-manifest.gradle" }
  }
  return [pscustomobject]@{ Receiver = $Map["receiver"]; Action = $Map["action"] }
}

# Un componente esportato e' ammesso come ricevitore dell'avviso di Pampa Store? Solo un <receiver> con quel nome (la forma la guarda
# Test-PampaAccountReceiver).
function Test-PampaAccountReceiverName($Component, $Policy) {
  return ($Component.Kind -eq "receiver" -and $Component.Name -eq $Policy.Receiver)
}

# I problemi del ricevitore dell'avviso (un elenco vuoto = in regola). [Components] viene da Read-LauncherFacts.
function Test-PampaAccountReceiver($Components, $Policy) {
  $problems = @()
  $name = $Policy.Receiver
  $found = @($Components | Where-Object { $_.Name -eq $name })
  if ($found.Count -ne 1) {
    $problems += "il ricevitore dell'avviso di Pampa Store $name deve esserci una volta sola nell'APK (trovati $($found.Count))"
  } else {
    $receiver = $found[0]
    if ($receiver.Kind -ne "receiver") { $problems += "$name deve essere un <receiver> (trovato <$($receiver.Kind)>)" }
    if ($receiver.Exported -eq $true) {
      if (@($receiver.Filters).Count -ne 1) {
        $problems += "<receiver> ${name}: esportato, deve avere un solo intent-filter (trovati $(@($receiver.Filters).Count))"
      } else {
        $filter = $receiver.Filters[0]
        if ((@($filter.Actions) -join "|") -ne $Policy.Action) {
          $problems += "<receiver> ${name}: il filtro deve avere la sola azione $($Policy.Action) (trovate $(@($filter.Actions) -join ', '))"
        }
        $others = @(@($filter.Categories | ForEach-Object { "category $_" }) + @($filter.Others))
        if ($others.Count -gt 0) { $problems += "<receiver> ${name}: il filtro non deve avere categorie ne' dati (trovati $($others -join ', '))" }
      }
    }
  }
  foreach ($component in $Components) {
    if ($component.Name -eq $name) { continue }
    $listens = @($component.Filters | Where-Object { @($_.Actions) -contains $Policy.Action }).Count -gt 0
    if ($listens) { $problems += "<$($component.Kind)> $($component.Name) ascolta $($Policy.Action): solo $name puo'" }
  }
  return , $problems
}

# I componenti di [Names] (disabledByDefault) presenti nell'APK devono essere spenti (android:enabled="false").
function Test-DisabledByDefault($Components, [string[]]$Names) {
  $problems = @()
  foreach ($component in $Components) {
    if ($Names -contains $component.Name -and $component.Enabled) {
      $problems += "<$($component.Kind)> $($component.Name) deve essere spento nel manifest dell'APK (android:enabled=`"false`")"
    }
  }
  return , $problems
}

# Il controllo intero sull'APK: aapt2, le due politiche dal file gradle, i problemi.
function Test-ApkPampaAccountReceiver([string]$Aapt2, [string]$Apk, $Policy, [string[]]$DisabledByDefault) {
  $dump = Invoke-Native -File $Aapt2 -Arguments @("dump", "xmltree", "--file", "AndroidManifest.xml", $Apk)
  if ($dump.Code -ne 0) { return , @("aapt2 dump xmltree fallito (ricevitore dell'avviso di Pampa Store)") }
  $components = Read-LauncherFacts $dump.Lines
  $problems = @()
  foreach ($problem in @(Test-PampaAccountReceiver $components $Policy)) { $problems += $problem }
  foreach ($problem in @(Test-DisabledByDefault $components $DisabledByDefault)) { $problems += $problem }
  return , $problems
}
