package qa.lab.core

import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec

inline fun <reified T : Any> StatementSpec.list(): List<T> = query(T::class.java).list().filterNotNull()

inline fun <reified T : Any> StatementSpec.one(): T = checkNotNull(query(T::class.java).single())

inline fun <reified T : Any> StatementSpec.oneOrNull(): T? = query(T::class.java).optional().orElse(null)
