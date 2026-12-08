/*
 * Copyright (c) 2026 libusbdac Project
 * UsbDacDescriptorCacheImpl.kt is part of libusbdac.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package dev.stz.usbdac.activation

import dev.stz.usbdac.protocol.UacPlaybackTopology
import java.util.concurrent.ConcurrentHashMap

// Changed for Lucen: kept in memory instead of a Room database, so the module needs no
// annotation processing. A device's descriptors are parsed again after the app restarts.

internal data class CachedUsbDacDescriptor(
    val topology: UacPlaybackTopology,
    val clockSupportedRates: List<Pair<Int, Int>>,
)

internal class UsbDacDescriptorCacheImpl : UsbDacDescriptorCache {
    private val entries = ConcurrentHashMap<String, CachedUsbDacDescriptor>()

    override fun get(vendorId: Int, productId: Int): CachedUsbDacDescriptor? = entries["$vendorId:$productId"]

    override fun put(
        vendorId: Int,
        productId: Int,
        topology: UacPlaybackTopology,
        clockSupportedRates: List<Pair<Int, Int>>,
    ) {
        entries["$vendorId:$productId"] = CachedUsbDacDescriptor(topology, clockSupportedRates)
    }
}
