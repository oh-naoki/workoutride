package app.cardbinder

import app.cardbinder.data.CardRepository
import app.cardbinder.platform.createDatabase
import app.cardbinder.platform.createImageStorage

/** 手動 DI。アプリ全体で 1 つ。 */
object AppGraph {
    private val database by lazy { createDatabase() }
    val imageStorage by lazy { createImageStorage() }
    val repository by lazy { CardRepository(database.cardDao(), imageStorage) }
}
