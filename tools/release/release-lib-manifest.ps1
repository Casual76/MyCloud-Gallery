$script:ArchiveNasProvider = "dev.pampa.mycloudgallery.integrations.ArchiveNasProvider"
$script:ArchiveNasPermission = "dev.pampa.mycloudgallery.permission.READ_NAS_CONFIGURATION"
$script:ArchiveNasAuthority = "dev.pampa.mycloudgallery.archive.nas"
$script:DynamicReceiverPermission = "dev.pampa.mycloudgallery.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

function Get-ApkManifestPolicy([string]$GradleText) {
  $allowed = [hashtable]::new([StringComparer]::Ordinal)
  foreach ($name in (Get-ManifestPolicyNames $GradleText "allowedExported")) { $allowed.Add($name, "") }
  $required = Get-ManifestPolicyMap $GradleText "exportedRequiresPermission"
  foreach ($name in $required.Keys) {
    if (-not $allowed.ContainsKey($name)) { throw "$name in exportedRequiresPermission manca in allowedExported" }
    if (-not $required[$name]) { throw "permesso vuoto per $name in exportedRequiresPermission" }
    $allowed[$name] = $required[$name]
  }
  if ($allowed[$script:ArchiveNasProvider] -cne $script:ArchiveNasPermission) {
    throw "ArchiveNasProvider manca in allowedExported o non richiede READ_NAS_CONFIGURATION in exportedRequiresPermission"
  }
  $permissions = foreach ($name in (Get-ManifestPolicyNames $GradleText "allowedPermissions")) {
    $name.Replace("{applicationId}", "dev.pampa.mycloudgallery")
  }
  if (-not $permissions -or $permissions -contains $script:ArchiveNasPermission) {
    throw "allowedPermissions deve elencare i permessi richiesti senza READ_NAS_CONFIGURATION"
  }
  return [pscustomobject]@{ AllowedExported = $allowed; AllowedPermissions = @($permissions) }
}

function Get-ApkManifestFacts([string]$Aapt2, [string]$Apk) {
  $dump = Invoke-Native -File $Aapt2 -Arguments @("dump", "xmltree", "--file", "AndroidManifest.xml", $Apk)
  if ($dump.Code -ne 0) { throw "aapt2 dump xmltree fallito: " + ($dump.Lines -join " | ") }
  $nodes = Read-ApkManifestNodes $dump.Lines
  $facts = [ordered]@{
    Debuggable = $false; AllowBackup = "(assente)"; SharedUserId = $null; Components = (Get-ApkComponents $nodes)
    DefinedPermissions = @(); RequestedPermissions = @()
  }
  foreach ($node in $nodes) {
    $a = $node.Attrs
    if ($node.Path -ceq "manifest") { $facts.SharedUserId = $a["sharedUserId"] }
    if ($node.Path -ceq "manifest/application") {
      $facts.Debuggable = Test-AaptTrue $a["debuggable"]
      if ($a.ContainsKey("allowBackup")) { $facts.AllowBackup = if (Test-AaptTrue $a["allowBackup"]) { "true" } else { "false" } }
    }
    if ($node.Element -cin @("permission", "permission-tree", "permission-group")) {
      $facts.DefinedPermissions += [pscustomobject]@{
        Name = (ConvertFrom-AaptString $a["name"]); Path = $node.Path; ProtectionLevel = $a["protectionLevel"]
      }
    }
    if ($node.Element -cmatch '^uses-permission(?:-|$)') {
      $facts.RequestedPermissions += [string](ConvertFrom-AaptString $a["name"])
    }
  }
  return $facts
}

function Test-ApkArchiveNasProvider($Manifest) {
  $found = @($Manifest.Components | Where-Object { $_.Name -eq $script:ArchiveNasProvider })
  if ($found.Count -ne 1) {
    "ArchiveNasProvider deve esserci una volta sola nell'APK (trovati $($found.Count))"
    return
  }
  $provider = $found[0]
  $node = $provider.Node
  $a = $node.Attrs
  if ($provider.Name -cne $script:ArchiveNasProvider -or $node.Path -cne "manifest/application/provider") {
    "ArchiveNasProvider deve essere un <provider> con nome esatto $script:ArchiveNasProvider"
  }
  if ((ConvertFrom-AaptString $a["authorities"]) -cne $script:ArchiveNasAuthority) {
    "ArchiveNasProvider richiede android:authorities=$script:ArchiveNasAuthority"
  }
  if ($a["exported"] -cnotmatch '^(true|0xffffffff)$') { "ArchiveNasProvider richiede android:exported=true" }
  if ($a["grantUriPermissions"] -cnotmatch '^(false|0x0+)$') { "ArchiveNasProvider richiede android:grantUriPermissions=false" }
  if ($provider.Permission -cne $script:ArchiveNasPermission) { "ArchiveNasProvider ha android:permission diverso da $script:ArchiveNasPermission" }
  foreach ($key in @("readPermission", "writePermission", "process", "directBootAware")) {
    if ($a.ContainsKey($key)) { "ArchiveNasProvider non ammette android:$key" }
  }
  foreach ($child in $node.Children) { "ArchiveNasProvider non ammette <$($child.Element)>" }
  foreach ($other in $Manifest.Components) {
    if ($other.Name -ceq $provider.Name -or $other.Node.Path -cne "manifest/application/provider") { continue }
    if (((ConvertFrom-AaptString $other.Node.Attrs["authorities"]) -split ";") -ccontains $script:ArchiveNasAuthority) {
      "un altro provider usa l'autorita' di ArchiveNasProvider"
    }
  }
}

function Test-ApkPermissions($Manifest, $Policy) {
  if ($null -ne $Manifest.SharedUserId) { "l'APK dichiara sharedUserId ($($Manifest.SharedUserId)): con la chiave condivisa (D32, L559) un'altra app Pampa potrebbe condividere i dati" }
  $seen = [hashtable]::new([StringComparer]::Ordinal)
  foreach ($defined in $Manifest.DefinedPermissions) {
    $name = $defined.Name
    if ($defined.Path -cne "manifest/permission" -or $name -cnotin @($script:ArchiveNasPermission, $script:DynamicReceiverPermission)) {
      "l'APK definisce un permesso proprio non ammesso ($name) (D32, C443)"
      continue
    }
    if ($seen.ContainsKey($name)) { "dichiarazione duplicata del permesso $name" }
    $seen[$name] = $true
    if ($defined.ProtectionLevel -cnotmatch '^(0x0*2|2|signature)$') { "$name richiede android:protectionLevel=signature puro" }
  }
  if (-not $seen.ContainsKey($script:ArchiveNasPermission)) { "manca la dichiarazione di $script:ArchiveNasPermission" }
  foreach ($name in $Manifest.RequestedPermissions) {
    if ($Policy.AllowedPermissions -cnotcontains $name) { "permesso fuori dall'elenco chiuso di verify-release-manifest.gradle: $name" }
  }
}
