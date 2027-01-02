package org.bakimgunlugu.core

/**
 * Araç ekranındaki bildirim: başlıkta değer ve yön, altında ölçüm saati. Sürücü bir bakışta okusun diye başka bir şey yazılmaz;
 * ekran okuyucu yerine araç [spoken] cümlesini okur.
 */
data class CarMessage(val title: String, val spoken: String, val zone: Zone) {
    enum class Zone { LOW, USUAL, STALE, NO_VALUE }

    /**
     * Bildirim her ölçümde yenilenir ama sürücünün dikkatini dağıtmasın diye yalnız araca bağlanınca, şeker düşünce ve değer
     * güncelliğini yitirince öne çıkar.
     */
    fun popsAfter(previous: Zone?) = previous == null || (zone != previous && (zone == Zone.LOW || zone == Zone.STALE))

    companion object {
        /** [low]: kişinin düşük uyarısı için seçtiği sınır. */
        fun of(glance: Glance, low: Int) = CarMessage(
            glance.title, glance.spoken,
            when (glance) {
                is Glance.Current -> if (glance.reading.mgdl < low) Zone.LOW else Zone.USUAL
                is Glance.Stale -> Zone.STALE
                else -> Zone.NO_VALUE
            },
        )
    }
}
