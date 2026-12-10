# Icone della galleria (Wave 3, Cantiere 8)

Tutte le icone della galleria sono `FluidIcons` (Material Symbols Rounded, peso 500): quelle dell'engine
(`dev.antigravity.fluidengine.ui.fluid.icons`) e, per i nomi che l'engine non ha, quelle generate qui come
estensioni di `FluidIcons` nel pacchetto `dev.pampa.mycloudgallery.core.designsystem.icons`. Si scrivono allo
stesso modo (`FluidIcons.Block`, `FluidIcons.Filled.Star`): cambia solo l'import del nome.

- `icone-galleria.txt`: l'elenco delle icone generate (stesso formato di `engine/tools/icons/fluid-icons.txt`).
- `icone-galleria.cache.json`: la cache delle sorgenti (rigenerare e `--check` non chiedono la rete).
- `corrispondenza-galleria.csv`: per ogni icona Material usata prima (`Icons.Rounded.X`, `Icons.Filled.X`,
  `Icons.AutoMirrored.Rounded.X`) la `FluidIcons` che la sostituisce e il suo import.

Rigenerare (dalla radice del repo; serve la rete solo per le icone nuove):

```
python3 engine/tools/icons/gen_fluid_icons.py --app core-designsystem/icons/icone-galleria.txt \
    --package dev.pampa.mycloudgallery.core.designsystem.icons \
    --out core-designsystem/src/main/kotlin/dev/pampa/mycloudgallery/core/designsystem/icons
```

Controllo senza rete: la stessa riga con `--check`. Il codice generato non si tocca a mano.
