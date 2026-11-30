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
package org.asteroidos.sync.watchmanager.protocol

/** What can be set on the watch, as the watch describes it */
data class Schema(val pages: List<Page>) {
    private val byKey = pages.flatMap { it.fields }.associateBy { it.key }

    fun field(key: String): Field? = byKey[key]

    /** Not when it cannot be set, or has no effect now */
    fun canSet(field: Field) = field.settable && (field.condition == null || field(field.condition)?.value != false)

    data class Page(val id: String, val label: String, val fields: List<Field>)

    data class Option(val id: String, val label: String)

    /** [value] is checked against [type]; null when it is not known */
    data class Field(
        val key: String,
        val label: String,
        val type: FieldType,
        val value: Any?,
        val default: Any?,
        val readOnly: Boolean,
        val available: Boolean,
        val condition: String?,
        val confirm: Boolean,
    ) {
        val settable get() = !readOnly && available

        fun with(value: Any?) = copy(value = if (type.accepts(value)) value else null)
    }

    data class Argument(val key: String, val label: String, val type: ArgumentType, val optional: Boolean)

    sealed interface ArgumentType {
        data class Text(val min: Int, val max: Int, val secret: Boolean) : ArgumentType
        data class Of(val type: FieldType) : ArgumentType
    }

    sealed interface FieldType {
        fun accepts(value: Any?): Boolean

        data object Bool : FieldType {
            override fun accepts(value: Any?) = value is Boolean
        }

        data class Number(val min: Long, val max: Long, val step: Long, val unit: String?) : FieldType {
            override fun accepts(value: Any?) = value is Long

            /** The nearest value that the watch takes */
            fun snap(value: Double): Long {
                val steps = Math.round((value.coerceIn(min.toDouble(), max.toDouble()) - min) / step)
                return minOf(min + steps * step, min + (max - min) / step * step)
            }
        }

        data class Choice(val options: List<Option>) : FieldType {
            override fun accepts(value: Any?) = value is String
        }

        data class Order(val options: List<Option>, val min: Int, val max: Int) : FieldType {
            override fun accepts(value: Any?) = value is List<*> && value.all { it is String }
        }

        data object Text : FieldType {
            override fun accepts(value: Any?) = value is String
        }

        data class Item(val list: String) : FieldType {
            override fun accepts(value: Any?) = value is String
        }

        data class Action(val arguments: List<Argument>) : FieldType {
            override fun accepts(value: Any?) = value == null
        }
    }

    companion object {
        /** Leaves out what it does not understand: pages without fields, fields of other types */
        fun of(body: Map<String, Any?>): Schema {
            val known = HashSet<String>()
            return Schema(body.list("pages").mapNotNull { page(it.map(), known) }.distinctBy { it.id })
        }

        private fun page(page: Body?, known: MutableSet<String>): Page? {
            val id = page?.get("id") as? String ?: return null
            val fields = (page["fields"] as? List<*>).orEmpty().mapNotNull { field(it.map()) }.filter { known.add(it.key) }
            return if (fields.isEmpty()) null else Page(id, page["label"] as? String ?: id, fields)
        }

        private fun field(field: Body?): Field? {
            val key = field?.get("key") as? String ?: return null
            val type = type(field) ?: return null
            val readOnly = field.bool("ro")
            if (type is FieldType.Text && !readOnly) return null
            return Field(
                key, field["label"] as? String ?: key, type,
                value = field["value"].takeIf(type::accepts),
                default = field["def"].takeIf(type::accepts),
                readOnly = readOnly,
                available = field["avail"] as? Boolean ?: true,
                condition = field["if"] as? String,
                confirm = field.bool("confirm"),
            )
        }

        private fun type(field: Body): FieldType? = when (field["type"]) {
            "bool" -> FieldType.Bool
            "int" -> number(field)
            "enum" -> options(field)?.let { FieldType.Choice(it) }
            "order" -> options(field)?.let {
                val max = (field["max"] as? Long ?: it.size.toLong()).coerceIn(0, it.size.toLong()).toInt()
                FieldType.Order(it, (field["min"] as? Long ?: 0).coerceIn(0, max.toLong()).toInt(), max)
            }
            "text" -> FieldType.Text
            "item" -> (field["list"] as? String)?.let { FieldType.Item(it) }
            // An action with an argument that cannot be asked for cannot be shown
            "action" -> (field["args"] as? List<*>).orEmpty().map { argument(it.map()) }
                .let { if (null in it) null else FieldType.Action(it.filterNotNull()) }
            else -> null
        }

        private fun number(field: Body): FieldType.Number? {
            val min = field["min"] as? Long ?: return null
            val max = field["max"] as? Long ?: return null
            val step = field["step"] as? Long ?: 1
            return if (min < max && step > 0 && max - min > 0) FieldType.Number(min, max, step, field["unit"] as? String) else null
        }

        private fun options(field: Body): List<Option>? = (field["options"] as? List<*>)?.mapNotNull {
            val option = it.map()
            (option?.get("id") as? String)?.let { id -> Option(id, option["label"] as? String ?: id) }
        }?.distinctBy { it.id }

        private fun argument(argument: Body?): Argument? {
            val key = argument?.get("key") as? String ?: return null
            val type = when (val name = argument["type"]) {
                "text", "secret" -> ArgumentType.Text(
                    (argument["min"] as? Long ?: 0).coerceIn(0, MAX_TEXT).toInt(),
                    (argument["max"] as? Long ?: MAX_TEXT).coerceIn(0, MAX_TEXT).toInt(),
                    name == "secret",
                )
                "bool", "int", "enum", "item" -> ArgumentType.Of(type(argument) ?: return null)
                else -> return null
            }
            return Argument(key, argument["label"] as? String ?: key, type, argument.bool("opt"))
        }

        private const val MAX_TEXT = 1024L
    }
}

/** An entry of a list on the watch */
data class Item(
    val id: String,
    val label: String,
    val preview: Boolean = false,
    val user: Boolean = false,
    val state: String? = null,
    val strength: Int = 0,
    val secure: Boolean = false,
    val autoconnect: Boolean = false,
    val detail: String? = null,
    val account: String? = null,
    val fixed: Boolean = false,
) {
    companion object {
        fun of(item: Body): Item {
            val id = item.text("id")
            return Item(
                id, item["label"] as? String ?: id, item.bool("preview"), item.bool("user"), item["state"] as? String,
                (item["strength"] as? Long ?: 0).coerceIn(0, 100).toInt(), item.bool("secure"), item.bool("autoconnect"),
                item["detail"] as? String, item["account"] as? String, item.bool("fixed"),
            )
        }
    }
}

class Preview(val mime: String, val data: ByteArray)
