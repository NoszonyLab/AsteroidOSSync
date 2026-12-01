/*
 * AsteroidOSSync
 * Copyright (c) 2026 AsteroidOS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.asteroidos.desk.ui

import org.asteroidos.desk.Trouble
import org.asteroidos.desk.texts.*

val Trouble.title
    get() = when (this) {
        Trouble.NO_ADDRESS -> Res.string.trouble_no_address
        Trouble.UNREACHABLE -> Res.string.trouble_unreachable
        Trouble.REFUSED -> Res.string.trouble_refused
        Trouble.HOST_KEY -> Res.string.trouble_host_key
        Trouble.KEY_REFUSED -> Res.string.trouble_key_refused
        Trouble.NO_KEY -> Res.string.trouble_no_key
        Trouble.OTHER_SYSTEM -> Res.string.trouble_other_system
        Trouble.NO_SERVICES -> Res.string.trouble_no_services
        Trouble.BROKEN -> Res.string.trouble_broken
    }

val Trouble.more
    get() = when (this) {
        Trouble.NO_ADDRESS -> Res.string.trouble_no_address_more
        Trouble.UNREACHABLE -> Res.string.trouble_unreachable_more
        Trouble.REFUSED -> Res.string.trouble_refused_more
        Trouble.HOST_KEY -> Res.string.trouble_host_key_more
        Trouble.KEY_REFUSED -> Res.string.trouble_key_refused_more
        Trouble.NO_KEY -> Res.string.trouble_no_key_more
        Trouble.OTHER_SYSTEM -> Res.string.trouble_other_system_more
        Trouble.NO_SERVICES -> Res.string.trouble_no_services_more
        Trouble.BROKEN -> Res.string.trouble_broken_more
    }

/** There is no way on with this pairing as it is; nothing like "connect anyway" */
val Trouble.needsPairing get() = this == Trouble.HOST_KEY || this == Trouble.NO_KEY || this == Trouble.KEY_REFUSED
