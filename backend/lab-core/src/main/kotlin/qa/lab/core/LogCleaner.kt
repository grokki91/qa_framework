package qa.lab.core

import java.io.FileOutputStream

/**
 * Очищает файл, который отдаёт `/actuator/logfile`. Без этого строка прошлого занятия выдала бы себя за сегодняшнюю.
 * Сервис дописывает в тот же файл, поэтому его нельзя удалять. В `docker compose logs` история остаётся.
 */
class LogCleaner(private val path: String) {
    fun clear() {
        if (path.isNotBlank()) FileOutputStream(path).close()
    }
}
