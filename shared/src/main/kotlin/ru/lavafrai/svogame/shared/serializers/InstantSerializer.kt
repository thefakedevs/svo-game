package ru.lavafrai.svogame.shared.serializers

import kotlinx.datetime.format.DateTimeComponents
import kotlinx.datetime.serializers.FormattedInstantSerializer
import kotlin.time.Instant

class InstantSerializer: FormattedInstantSerializer(
    "ru.lavafrai.svogame.shared.serializers.InstantSerializer",
    DateTimeComponents.Formats.ISO_DATE_TIME_OFFSET
) {
}