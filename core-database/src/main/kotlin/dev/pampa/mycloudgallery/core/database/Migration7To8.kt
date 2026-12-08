package dev.pampa.mycloudgallery.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v7 -> v8 (Migrazione Fluid Engine 4.0 R35, Fase 4, decisione `D-R35-2`):
 * aggiunge a `media_version` la colonna nullable `edit_recipe` (`TEXT`) per salvare la ricetta
 * serializzata di `:engine-editor` (`FluidImageEdit.encode()`, formato `fluid-edit/1`) sulle versioni
 * `VersionKind.EDITED`, così riaprendo «Modifica» si riparte sempre dai byte `ORIGINAL` + ricetta
 * precedente senza perdita generazionale.
 *
 * Mai distruttiva: una colonna nullable in più; le versioni esistenti restano intatte con `edit_recipe = NULL`.
 * Su API 29 (SQLite 3.22) niente `DROP COLUMN`.
 */
internal object Migration7To8 : Migration(7, 8) {

  override fun migrate(db: SupportSQLiteDatabase) {
    db.execSQL("ALTER TABLE `media_version` ADD COLUMN `edit_recipe` TEXT")
  }
}
