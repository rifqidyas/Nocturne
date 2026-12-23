package dev.spooteer.data.together

import dev.spooteer.i18n.tr

/** Texts the phone's and the Windows screen share. */
object TogetherTexts {
    fun invite(code: String) = tr(
        "Dengar bareng aku di Nocturne! Di HP: Beranda → ikon teman. Di Windows: Dengar bersama. Masukkan kode: $code",
        "Listen with me on Nocturne! On a phone: Home → friends icon. On Windows: Listen together. Enter the code: $code",
    )

    fun of(end: TogetherEnd) = when (end) {
        TogetherEnd.BY_HOST -> tr("Sesi sudah diakhiri oleh pembuatnya.", "The host ended the session.")
        TogetherEnd.NOT_FOUND -> tr("Tidak ada sesi dengan kode itu. Periksa lagi kodenya.", "There is no session with that code. Check the code again.")
        TogetherEnd.LOST -> tr("Pembuat sesi sudah lama tidak terhubung, jadi sesinya berakhir.", "The host has been gone for a while, so the session is over.")
    }

    fun of(note: ListenNote) = when (note) {
        ListenNote.PAUSED_HERE -> tr("Musik dijeda di perangkat ini saja. Tekan putar untuk menyusul.", "The music is paused on this device only. Press play to catch up.")
        ListenNote.CANT_PLAY -> tr("Lagu ini tidak bisa diputar di perangkat ini. Kamu ikut lagi di lagu berikutnya.", "This song can't be played on this device. You'll join in again with the next one.")
    }
}
