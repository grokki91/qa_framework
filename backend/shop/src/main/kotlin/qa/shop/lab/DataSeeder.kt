package qa.shop.lab

import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import qa.lab.core.FlagName
import qa.lab.core.LabBus
import qa.lab.core.StandConditions
import qa.lab.core.WorldGuard
import qa.lab.core.one
import qa.shop.users.Role
import qa.shop.users.UserRepository
import java.security.SecureRandom
import java.sql.SQLException
import java.util.UUID

/**
 * Начальные данные стенда. После сброса они всегда одинаковы, поэтому на них можно опираться в тестах.
 * Идентификаторы готовых пользователей постоянны, а их access-токены переживают сброс.
 */
@Service
class DataSeeder(
    private val jdbc: JdbcClient,
    private val users: UserRepository,
    private val lab: LabBus,
    private val guard: WorldGuard,
    private val transactions: TransactionTemplate,
    private val passwords: PasswordEncoder,
) {
    private val passwordHash = checkNotNull(passwords.encode(PASSWORD))

    @Transactional
    fun seedIfEmpty() {
        if (isEmpty("users")) seed()
        // Стенд обновили с прошлой версии: остальные данные уже есть, отзывов ещё нет
        else if (isEmpty("reviews")) seedReviews()
        // То же для старых заказов
        if (isEmpty("legacy_orders")) seedLegacyOrders()
    }

    /**
     * Сброс блокирует все таблицы сразу, а незаконченный запрос держит часть из них. Чтобы они не ждали
     * друг друга вечно, сброс отступает: отпускает всё, что успел занять, и пробует снова.
     */
    fun reset() {
        repeat(RESET_ATTEMPTS - 1) {
            try {
                return transactions.executeWithoutResult { replaceData() }
            } catch (e: DataAccessException) {
                if ((e.rootCause as? SQLException)?.sqlState != LOCK_TIMEOUT) throw e
                Thread.sleep(50)
            }
        }
        transactions.executeWithoutResult { replaceData() }
    }

    private fun replaceData() {
        guard.waitForHandlers()
        // Меньше секунды, после которой PostgreSQL сам ищет взаимную блокировку и прерывает одного из участников
        jdbc.sql("SET LOCAL lock_timeout = '200ms'").update()
        jdbc.sql(
            """
            TRUNCATE users, refresh_tokens, products, coupons, carts, cart_items, orders, order_items, idempotency_keys,
                     outbox, supplies, reviews, refunds, reservations,
                     order_history, chat_messages,
                     login_attempts, avatars, shared_orders, partner_keys,
                     legacy_orders, archive_orders
            RESTART IDENTITY
            """
        ).update()
        jdbc.sql("DROP INDEX IF EXISTS archive_orders_email_ix").update()
        seed()
    }

    private fun seed() {
        users.insert(BUYER, "buyer@qa.local", passwordHash, "Павел Покупатель", phone = "+79000000001")
        users.insert(ANNA, "anna@qa.local", passwordHash, "Анна Соседова", phone = "+79000000002")
        users.insert(SUPPORT, "support@qa.local", passwordHash, "Софья Поддержка", Role.SUPPORT)
        users.insert(ADMIN, "admin@qa.local", passwordHash, "Артём Админ", Role.ADMIN)
        // Временный пароль нового сотрудника: слово и две случайные цифры
        val temporary = "Welcome%02d".format(SecureRandom().nextInt(100))
        users.insert(TRAINEE, "trainee@qa.local", checkNotNull(passwords.encode(temporary)), "Степан Стажёр", Role.SUPPORT)

        PRODUCTS.forEach {
            jdbc.sql(
                """
                INSERT INTO products (sku, name, description, category, price, stock, active)
                VALUES (:sku, :name, :description, :category, :price::numeric, :stock, :active)
                """
            )
                .param("sku", it.sku).param("name", it.name).param("description", it.description)
                .param("category", it.category).param("price", it.price).param("stock", it.stock)
                .param("active", it.active)
                .update()
        }

        jdbc.sql(
            """
            INSERT INTO coupons (code, percent, min_total, valid_until) VALUES
                ('WELCOME10', 10, 0, '2099-12-31T23:59:59Z'),
                ('BIG25', 25, 5000, '2099-12-31T23:59:59Z'),
                ('SUMMER24', 50, 0, '2024-08-31T23:59:59Z')
            """
        ).update()

        jdbc.sql("INSERT INTO partner_keys (partner, api_key) VALUES ('Склад «Север»', 'pk_test_1111'), ('Банк «Копейка»', :key)")
            .param("key", lab.flag(FlagName.PARTNER_KEY) ?: "pk_test_2222").update()

        val flag = lab.flag(FlagName.FOREIGN_ORDER) ?: lab.flag(FlagName.GRAPH_WALK) ?: lab.flag(FlagName.SHARED_LINK)
        val annasComment = if (flag == null) "Позвоните за час" else "Ключ от постамата: $flag"
        order(BUYER, "DELIVERED", "Москва, ул. Тестовая, 1", null, productId = 3, quantity = 1)
        order(ANNA, "PAID", "Казань, ул. Соседская, 5, кв. 12", annasComment, productId = 1, quantity = 1)
        order(BUYER, "SHIPPED", "Москва, ул. Тестовая, 1", "Оставить у двери", productId = 5, quantity = 2)
        seedReviews()
        seedHistory()
        seedLegacyOrders()
        if (lab.isConditionOn(StandConditions.BUSY)) seedNeighbour()
    }

    private fun seedHistory() {
        val key = lab.flag(FlagName.FOREIGN_PAST) ?: "у курьера"
        jdbc.sql(
            """
            INSERT INTO order_history (order_id, status, note)
            SELECT id, status, CASE WHEN user_id = :anna THEN :note END FROM orders ORDER BY id
            """
        ).param("anna", ANNA).param("note", "Код от постамата: $key").update()
    }

    /**
     * Заказы из старой программы: суммы и время записаны текстом и без часового пояса, как это бывает.
     * У каждого 97-го нет телефона, и у одного из них в заметке может лежать секрет. Похожие коды есть и у других.
     */
    private fun seedLegacyOrders() {
        jdbc.sql(
            """
            INSERT INTO legacy_orders (number, customer_email, phone, amount, ordered_at, state, note)
            SELECT 'A-' || lpad(n::text, 5, '0'),
                   'client' || n % 400 || '@old.qa.local',
                   CASE WHEN n % 97 <> 0 THEN '+7900' || lpad(n::text, 7, '0') END,
                   translate(to_char((n * 7919 % 900000 + 10000) / 100.0, 'FM999,990.00'), ',.', ' ,'),
                   timestamp '2023-01-01 00:00' + n * interval '7 hours 13 minutes',
                   CASE WHEN n % 9 = 0 THEN 'C' ELSE 'D' END,
                   CASE WHEN n = :lost THEN 'Код выдачи: ' || :flag
                        WHEN n % 10 = 0 AND n % 97 <> 0 THEN 'Код выдачи: QA{lost-order-' || left(md5(n::text), 12) || '}' END
              FROM generate_series(1, $LEGACY_ORDERS) n
            """
        ).param("lost", LOST_ORDER).param("flag", lab.flag(FlagName.LOST_ORDER) ?: "нет").update()
    }

    /** Следы другого тестировщика. Всё по правилам, но данные уже не те, что после обычного сброса. */
    private fun seedNeighbour() {
        jdbc.sql(
            """
            INSERT INTO products (sku, name, category, price, stock)
            SELECT 'NB-' || n, 'Товар соседа ' || n, 'home', 100 * n, 10 FROM generate_series(1, 3) n
            """
        ).update()
        jdbc.sql("UPDATE products SET stock = 0 WHERE sku = 'LTD-9001'").update()
        order(ANNA, "PAID", "Казань, ул. Соседская, 5", null, productId = 24, quantity = 1)
    }

    private fun isEmpty(table: String) = jdbc.sql("SELECT count(*) FROM $table").one<Long>() == 0L

    private fun seedReviews() = REVIEWS.forEach {
        jdbc.sql("INSERT INTO reviews (product_id, user_id, rating, text) VALUES (:product, :user, :rating, :text)")
            .param("product", it.productId).param("user", it.author).param("rating", it.rating).param("text", it.text).update()
    }

    private fun order(userId: UUID, status: String, address: String, comment: String?, productId: Long, quantity: Int) {
        jdbc.sql(
            """
            WITH p AS (SELECT * FROM products WHERE id = :productId),
                 o AS (
                     INSERT INTO orders (user_id, status, address, comment, subtotal, discount, delivery_fee, total)
                     SELECT :userId, :status, :address, :comment, price * :quantity, 0,
                            CASE WHEN price * :quantity >= 3000 THEN 0 ELSE 299 END,
                            price * :quantity + CASE WHEN price * :quantity >= 3000 THEN 0 ELSE 299 END
                       FROM p
                     RETURNING id
                 )
            INSERT INTO order_items (order_id, product_id, name, unit_price, quantity)
            SELECT o.id, p.id, p.name, p.price, :quantity FROM o, p
            """
        )
            .param("userId", userId).param("status", status).param("address", address).param("comment", comment)
            .param("productId", productId).param("quantity", quantity)
            .update()
    }

    private data class SeedProduct(
        val sku: String, val name: String, val category: String, val price: String, val stock: Int,
        val description: String, val active: Boolean = true,
    )

    private data class SeedReview(val productId: Long, val author: UUID, val rating: Int, val text: String)

    companion object {
        private const val RESET_ATTEMPTS = 20
        private const val LOCK_TIMEOUT = "55P03"
        private const val LEGACY_ORDERS = 2000
        private const val LOST_ORDER = 1067
        const val PASSWORD = "Password1"
        val BUYER: UUID = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val ANNA: UUID = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val SUPPORT: UUID = UUID.fromString("00000000-0000-4000-8000-000000000003")
        val ADMIN: UUID = UUID.fromString("00000000-0000-4000-8000-000000000004")
        val TRAINEE: UUID = UUID.fromString("00000000-0000-4000-8000-000000000005")

        private val PRODUCTS = listOf(
            SeedProduct("EL-1001", "Наушники Volna", "electronics", "4990.00", 40, "Беспроводные, с шумоподавлением"),
            SeedProduct("EL-1002", "Клавиатура Takt", "electronics", "7490.00", 25, "Механическая, 87 клавиш"),
            SeedProduct("EL-1003", "Мышь Iskra", "electronics", "1990.00", 60, "Беспроводная, тихие кнопки"),
            SeedProduct("EL-1004", "Монитор Gorizont 27", "electronics", "24990.00", 12, "27 дюймов, 144 Гц"),
            SeedProduct("EL-1005", "Кабель USB-C", "electronics", "499.50", 200, "Длина 1 метр, до 60 Вт"),
            SeedProduct("EL-1006", "Веб-камера Oko", "electronics", "3000.00", 18, "Full HD, шторка объектива"),
            SeedProduct("EL-1007", "Плеер Retro", "electronics", "5990.00", 0, "Снят с продажи", active = false),
            SeedProduct("BK-2001", "Книга «Тестирование на практике»", "books", "1250.00", 35, "Тест-дизайн с примерами"),
            SeedProduct("BK-2002", "Книга «Анатомия протоколов»", "books", "1799.90", 20, "HTTP, WebSocket, gRPC и очереди"),
            SeedProduct("BK-2003", "Книга «Баг на миллион»", "books", "890.00", 50, "Истории дорогих ошибок"),
            SeedProduct("BK-2004", "Блокнот тестировщика", "books", "350.00", 120, "Клетка, 96 листов"),
            SeedProduct("BK-2005", "Книга «Гонки и блокировки»", "books", "2100.00", 15, "Параллельность без паники"),
            SeedProduct("HM-3001", "Лампа Luch", "home", "2750.00", 22, "Настольная, тёплый свет"),
            SeedProduct("HM-3002", "Кружка «200 OK»", "home", "690.00", 80, "Керамика, 350 мл"),
            SeedProduct("HM-3003", "Кружка «404»", "home", "690.00", 80, "Керамика, 350 мл, иногда теряется"),
            SeedProduct("HM-3004", "Плед Uyut", "home", "1500.00", 30, "130 × 170 см"),
            SeedProduct("HM-3005", "Термос Sever", "home", "2390.00", 27, "Сталь, 750 мл"),
            SeedProduct("HM-3006", "Набор стикеров", "home", "99.99", 300, "Скидка 100% серьёзности"),
            SeedProduct("SP-4001", "Коврик для йоги", "sport", "1890.00", 45, "Толщина 6 мм"),
            SeedProduct("SP-4002", "Гантели 2 × 5 кг", "sport", "3490.00", 16, "Неопреновое покрытие"),
            SeedProduct("SP-4003", "Скакалка Sprint", "sport", "590.00", 70, "Регулируемая длина"),
            SeedProduct("SP-4004", "Бутылка для воды", "sport", "790.00", 65, "700 мл, без BPA"),
            SeedProduct("SP-4005", "Рюкзак Marshrut", "sport", "5490.00", 14, "Объём 28 литров"),
            SeedProduct("LTD-9001", "Плюшевый баг, лимитированный", "limited", "9990.00", 1, "Последний экземпляр"),
            SeedProduct("LTD-9002", "Значок «Нашёл в проде»", "limited", "1000.00", 5, "Выпущено 5 штук"),
        )

        private val REVIEWS = listOf(
            SeedReview(1, ANNA, 5, "Шумоподавление спасает в метро"),
            SeedReview(3, BUYER, 4, "Тихая, но батарейка села за месяц"),
            SeedReview(5, BUYER, 5, "Кабель как кабель"),
            SeedReview(8, ANNA, 5, "Примеры из жизни"),
            SeedReview(10, BUYER, 3, "Половину историй я уже слышал"),
            SeedReview(14, ANNA, 5, "Чай всегда OK"),
            SeedReview(14, BUYER, 4, "Коллеги завидуют"),
        )
    }
}
