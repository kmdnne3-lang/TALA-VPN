// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.aimobix

import com.tala.vpn.core.contract.ConnectionState
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.core.engine.EngineProfile

/**
 * Constant documentation strings (Persian + English) shown on the
 * Aimobix engine's detail page in the UI. Facts only, no promises.
 */
object IntegrationReport {

    // ---------------------------------------------------------------- English

    const val TITLE_EN: String = "Aimobix — not available"

    val SUMMARY_EN: String = """
        TALA cannot integrate Aimobix's connection methods, and this is
        reported honestly rather than faked:

        - The Aimobix repository contains only README, NOTICE and LICENSE
          (Apache-2.0). No source code, SDK or API is published.
        - Lantern: GPL-3 radiance core, no embeddable SDK. A native build
          is possible via AetherMobile's scripts/build-lantern.sh but is
          not shipped in TALA.
        - Proton VPN: an account-based standalone app, not an embeddable
          engine. Official route: the Proton VPN Android app.
        - Mozilla VPN: no public Android SDK/API. Official route: the
          Mozilla VPN app.
    """.trimIndent()

    const val SELECTABLE_NOTE_EN: String =
        "This engine stays visible in the diagnostics for transparency but " +
            "is marked not selectable; connect() always refuses with the " +
            "documented reason."

    // --------------------------------------------------------------- Persian

    const val TITLE_FA: String = "Aimobix — در دسترس نیست"

    val SUMMARY_FA: String = """
        تالا نمی‌تواند روش‌های اتصال Aimobix را یکپارچه کند و این موضوع
        صادقانه گزارش می‌شود، نه به‌صورت ساختگی:

        - مخزن Aimobix فقط شامل README و NOTICE و LICENSE است
          (Apache-2.0). هیچ سورس‌کد، SDK یا API منتشر نشده است.
        - Lantern: هستهٔ radiance با مجوز GPL-3 و بدون SDK قابل‌جاسازی.
          ساخت نیتیو از راه scripts/build-lantern.sh در AetherMobile
          ممکن است ولی در تالا عرضه نشده است.
        - Proton VPN: یک اپ مستقل مبتنی بر حساب کاربری است، نه موتور
          قابل‌جاسازی. راه رسمی: اپ رسمی Proton VPN.
        - Mozilla VPN: SDK یا API عمومی اندروید ندارد. راه رسمی:
          اپ رسمی Mozilla VPN.
    """.trimIndent()

    const val SELECTABLE_NOTE_FA: String =
        "این موتور فقط برای شفافیت در بخش عیب‌یابی دیده می‌شود؛ انتخاب آن " +
            "در رابط کاربری غیرفعال است و connect() همیشه با دلیلِ مستند " +
            "رد می‌شود."

    /** Combined bilingual report used by the UI detail page. */
    val bilingualSummary: String
        get() = "$SUMMARY_EN\n\n$SUMMARY_FA"
}
