package com.notifilter.anonymize

import com.notifilter.classify.NotificationInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** All data below is invented. */
class AnonymizerTest {

    private class FakeContacts(private val list: List<String> = emptyList()) : ContactNameSource {
        override fun names() = list
    }

    private fun input(
        title: String = "Банк",
        text: String,
        category: String? = null,
        fromContact: Boolean = false,
        appLabel: String = "Застосунок",
    ) = NotificationInput(
        key = "k", packageName = "com.example.app", appLabel = appLabel, title = title, text = text,
        category = category, channelId = null, postedAt = 0L, isFromContact = fromContact,
    )

    private fun anon(text: String, contacts: List<String> = emptyList()) =
        LayeredAnonymizer(FakeContacts(contacts)).anonymize(input(text = text))

    private fun t(text: String, contacts: List<String> = emptyList()) = anon(text, contacts).text

    // ---- links ----
    @Test fun httpLink() = assertEquals("Дивись [ПОСИЛАННЯ] зараз", t("Дивись https://shop.example.com/sale?id=77 зараз"))
    @Test fun wwwLink() = assertEquals("Сайт [ПОСИЛАННЯ].", t("Сайт www.example.ua/promo."))
    @Test fun bareDomainLink() = assertEquals("Деталі: [ПОСИЛАННЯ]", t("Деталі: bank-example.com.ua/pay"))

    // ---- email ----
    @Test fun email() = assertEquals("Лист від [EMAIL] отримано", t("Лист від ivan.petrenko@example.com отримано"))
    @Test fun emailBeforeLinkRegexNotBroken() = assertEquals("Пишіть на [EMAIL]", t("Пишіть на support@shop.example.ua"))

    // ---- IBAN ----
    @Test fun ibanCompact() = assertEquals("Рахунок [IBAN]", t("Рахунок UA213223130000026007233566001"))
    @Test fun ibanGrouped() = assertEquals("На [IBAN] надійшло", t("На UA21 3223 1300 0002 6007 2335 6600 1 надійшло"))

    // ---- cards ----
    @Test fun cardFull() = assertEquals("Картка [КАРТКА] заблокована", t("Картка 4444 3333 2222 1111 заблокована"))
    @Test fun cardDashes() = assertEquals("Картка [КАРТКА]", t("Картка 4444-3333-2222-1111"))
    @Test fun cardMasked() = assertEquals("Оплата з [КАРТКА]", t("Оплата з 5375 41** **** 1234"))
    @Test fun cardShortMask() = assertEquals("Списано з картки [КАРТКА]", t("Списано з картки *1234"))
    @Test fun cardBulletMask() = assertEquals("Картка [КАРТКА] активна", t("Картка •••• 4321 активна"))

    // ---- phones ----
    @Test fun phoneInternational() = assertEquals("Дзвінок з [ТЕЛЕФОН]", t("Дзвінок з +380671234567"))
    @Test fun phoneSpaced() = assertEquals("Телефонуйте [ТЕЛЕФОН]", t("Телефонуйте +380 67 123 45 67"))
    @Test fun phoneLocal() = assertEquals("Зв'яжіться: [ТЕЛЕФОН]", t("Зв'яжіться: 0671234567"))
    @Test fun phoneDashes() = assertEquals("Тел. [ТЕЛЕФОН]", t("Тел. 050-123-45-67"))
    @Test fun phoneBrackets() = assertEquals("Тел. [ТЕЛЕФОН]", t("Тел. (093) 123 45 67"))

    // ---- amounts ----
    @Test fun amountThousands() = assertEquals("Списано [СУМА] за покупку", t("Списано 1 299,00 грн за покупку"))
    @Test fun amountNbsp() = assertEquals("Поповнення [СУМА].", t("Поповнення 12 500.50 грн."))
    @Test fun amountSimple() = assertEquals("Ціна [СУМА]", t("Ціна 250 грн"))
    @Test fun amountSymbol() = assertEquals("Оплата [СУМА]", t("Оплата 45,99 ₴"))
    @Test fun amountDollar() = assertEquals("Total [СУМА]", t("Total \$19.99"))

    // ---- codes and numbers ----
    @Test fun smsCode6() = assertEquals("Ваш код підтвердження: [КОД]", t("Ваш код підтвердження: 482915"))
    @Test fun smsCode4() = assertEquals("PIN [КОД] нікому не повідомляйте", t("PIN 7391 нікому не повідомляйте"))
    @Test fun smsCode8() = assertEquals("Code [КОД]", t("Code 12345678"))
    @Test fun longNumber() = assertEquals("ТТН [НОМЕР] прибула", t("ТТН 20450123456789 прибула"))
    @Test fun nineDigits() = assertEquals("Номер [НОМЕР]", t("Номер 123456789"))

    // ---- order of layers ----
    @Test fun cardNotSplitIntoCodes() = assertEquals("[КАРТКА]", t("4444 3333 2222 1111"))
    @Test fun phoneNotTurnedIntoNumber() = assertEquals("[ТЕЛЕФОН]", t("+380501234567"))
    @Test fun amountNotTurnedIntoCode() = assertEquals("[СУМА]", t("12345 грн"))

    // ---- contact names ----
    @Test fun nameNominative() = assertEquals("[ІМ'Я] написала", t("Олена написала", listOf("Олена Коваль")))
    @Test fun nameGenitive() = assertEquals("Лист від [ІМ'Я]", t("Лист від Олени", listOf("Олена Коваль")))
    @Test fun nameInstrumental() = assertEquals("Розмова з [ІМ'Я]", t("Розмова з Оленою", listOf("Олена")))
    @Test fun surnameCase() = assertEquals("Привіт, [ІМ'Я]!", t("Привіт, Ковалю!", listOf("Олена Коваль")))
    @Test fun shortName() = assertEquals("Дзвонила [ІМ'Я]", t("Дзвонила Оля", listOf("Оля")))
    @Test fun lowerCaseWord() = assertEquals("від [ІМ'Я] нове", t("від андрія нове", listOf("Андрій")))
    @Test fun unrelatedWordKept() = assertEquals("Привіт світ", t("Привіт світ", listOf("Олена Коваль")))
    @Test fun noContactsNoReplace() = assertEquals("Олена написала", t("Олена написала"))
    @Test fun placeholderNotRewrittenByName() = assertEquals("[КОД] у [ПОСИЛАННЯ]", t("1234 у https://x.example.com", listOf("Кодзик")))

    // ---- sender title ----
    @Test fun titleFromContact() {
        val r = LayeredAnonymizer(FakeContacts()).anonymize(input(title = "Олена Коваль", text = "Привіт", fromContact = true))
        assertEquals("[КОНТАКТ]", r.title)
    }

    @Test fun titleMatchesContactName() {
        val r = LayeredAnonymizer(FakeContacts(listOf("Мама"))).anonymize(input(title = "Мама", text = "Привіт"))
        assertEquals("[КОНТАКТ]", r.title)
    }

    @Test fun titleUnknownPerson() {
        val r = LayeredAnonymizer(FakeContacts()).anonymize(input(title = "Богдан Мельник", text = "Привіт", category = "msg"))
        assertEquals("[ВІДПРАВНИК]", r.title)
    }

    @Test fun titleServiceNameKept() {
        val r = LayeredAnonymizer(FakeContacts()).anonymize(
            input(title = "Нова Пошта", text = "Посилка прибула", category = "msg", appLabel = "Нова Пошта"),
        )
        assertEquals("Нова Пошта", r.title)
    }

    @Test fun titleServiceNameKeptWithoutMessageCategory() {
        val r = LayeredAnonymizer(FakeContacts()).anonymize(input(title = "Ощад Банк", text = "Привіт"))
        assertEquals("Ощад Банк", r.title)
    }

    @Test fun titleRegexApplied() {
        val r = LayeredAnonymizer(FakeContacts()).anonymize(input(title = "Дзвінок +380501234567", text = "x"))
        assertEquals("Дзвінок [ТЕЛЕФОН]", r.title)
    }

    // ---- isSafe ----
    @Test fun safeAfterFullScrub() {
        val r = anon("Ваш код 482915. Картка *1234, сума 1 299,00 грн, +380671234567")
        assertFalse(r.unsafe)
    }

    @Test fun leftoverFourDigitsUnsafe() = assertTrue(anon("Зустріч о 12:30").unsafe)
    @Test fun leftoverThreeDigitsSafe() = assertFalse(anon("Кімната 305").unsafe)
    @Test fun atSignUnsafe() = assertTrue(anon("Пишіть @ivan_ua у телеграм").unsafe)
    @Test fun plainTextSafe() = assertFalse(anon("Нове повідомлення в чаті").unsafe)

    @Test fun isSafeFunction() {
        assertTrue(LayeredAnonymizer.isSafe("abc 123"))
        assertFalse(LayeredAnonymizer.isSafe("abc 1234"))
        assertFalse(LayeredAnonymizer.isSafe("a@b"))
    }

    // ---- misc ----
    @Test fun fullSmsExample() {
        val r = anon("Оплата 1 299,00 грн. Картка 5375 41** **** 1234. Код 482915. Підтримка +380 44 123 45 67")
        assertEquals("Оплата [СУМА]. Картка [КАРТКА]. Код [КОД]. Підтримка [ТЕЛЕФОН]", r.text)
        assertFalse(r.unsafe)
    }

    @Test fun contactsSourceThrowingSkipsNameLayer() {
        val failing = object : ContactNameSource {
            override fun names(): List<String> = error("no permission")
        }
        val r = LayeredAnonymizer(failing).anonymize(input(text = "Код 123456"))
        assertEquals("Код [КОД]", r.text)
    }

    // ---- sensitive apps ----
    @Test fun sensitiveAppsParse() {
        val s = SensitiveApps.parse("""{"packages":["com.android.mms","ua.example.bank"]}""")
        assertTrue(s.isSensitive("com.android.mms"))
        assertFalse(s.isSensitive("com.example.game"))
        assertTrue(s.isSensitive("com.example.always", extra = setOf("com.example.always")))
    }

    @Test fun sensitiveAppsFileContainsSmsAndDialer() {
        val text = java.io.File("src/main/res/raw/sensitive_apps.json").readText()
        val s = SensitiveApps.parse(text)
        assertTrue(s.isSensitive("com.google.android.apps.messaging"))
        assertTrue(s.isSensitive("com.google.android.dialer"))
        assertTrue(s.isSensitive("ua.privatbank.ap24"))
    }
}
