package io.skrastrek.api.toolkit.ktor.openapi

import io.ktor.openapi.GenericElement
import io.ktor.openapi.JsonSchema
import io.ktor.openapi.JsonSchemaDiscriminator
import io.ktor.openapi.JsonType
import io.ktor.openapi.ReferenceOr
import io.ktor.openapi.jsonSchema
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline
import kotlin.test.Test
import kotlin.test.assertEquals

class ApiSchemaInferenceTest {
    @Serializable
    enum class Visibility { PUBLIC, PRIVATE }

    @JvmInline
    @Serializable
    value class EventId(
        val value: String,
    )

    @Serializable
    data class LocationResponse(
        val name: String,
    )

    @Serializable
    sealed interface Field

    @Serializable
    @SerialName("string")
    data class StringField(
        val maxLength: Int? = null,
    ) : Field

    @Serializable
    @SerialName("number")
    data class NumberField(
        val unit: String,
    ) : Field

    @Serializable
    sealed interface Input

    @Serializable
    @SerialName("string")
    data class StringInput(
        val value: String,
    ) : Input

    @Serializable
    data class EventResponse(
        val id: EventId,
        @JsonSchema.MinLength(1)
        val name: String,
        val description: String? = null,
        val visibility: Visibility,
        val location: LocationResponse?,
        @JsonSchema.MinItems(1)
        val fields: List<Field> = emptyList(),
        val inputs: List<Input>,
        @JsonSchema.Format("date-time")
        val start: String,
        @JsonSchema.Minimum(1.0)
        val capacity: Int,
        val labels: Map<String, String>,
        val children: List<EventResponse>,
    )

    private val inference =
        ApiSchemaInference(
            listOf(
                ApiSchema("Event", EventResponse.serializer()),
                ApiSchema("Location", LocationResponse.serializer()),
                ApiSchema("StringFieldDefinition", StringField.serializer()),
                ApiSchema("StringFieldInput", StringInput.serializer()),
            ),
        )

    private val event = inference.jsonSchema<EventResponse>()

    private fun property(name: String) = (event.properties!!.getValue(name) as ReferenceOr.Value).value

    @Test
    fun `classes are named by their api schema or else their simple name`() {
        assertEquals("Event", event.title)
        assertEquals("Location", property("location").title)
        assertEquals("Visibility", property("visibility").title)
    }

    @Test
    fun `classes without an api schema are named by the schema name of their simple name`() {
        val renamed = ApiSchemaInference(emptyList(), schemaName = { it.removeSuffix("Response") }).jsonSchema<EventResponse>()
        assertEquals("Event", renamed.title)
        assertEquals("Location", (renamed.properties!!.getValue("location") as ReferenceOr.Value).value.title)
        assertEquals("Visibility", (renamed.properties!!.getValue("visibility") as ReferenceOr.Value).value.title)
    }

    @Test
    fun `properties are required unless optional or nullable and nullable ones are not typed as null`() {
        assertEquals(listOf("id", "name", "visibility", "inputs", "start", "capacity", "labels", "children"), event.required)
        assertEquals(JsonSchema(type = JsonType.STRING), property("description"))
        assertEquals(JsonType.OBJECT, property("location").type)
    }

    @Test
    fun `enums are named schemas`() {
        assertEquals(
            JsonSchema(
                type = JsonType.STRING,
                title = "Visibility",
                enum = listOf(GenericElement("PUBLIC"), GenericElement("PRIVATE")),
            ),
            property("visibility"),
        )
    }

    @Test
    fun `value classes are their value and maps are objects`() {
        assertEquals(JsonSchema(type = JsonType.STRING), property("id"))
        assertEquals(JsonSchema(type = JsonType.OBJECT), property("labels"))
    }

    @Test
    fun `constraint annotations apply to properties of their type`() {
        assertEquals(1, property("name").minLength)
        assertEquals("date-time", property("start").format)
        assertEquals(1.0, property("capacity").minimum)
        assertEquals(1, property("fields").minItems)
    }

    @Test
    fun `sealed types are oneOf their named subclasses with a discriminator`() {
        val field = (property("fields").items as ReferenceOr.Value).value
        assertEquals("Field", field.title)
        assertEquals(
            JsonSchemaDiscriminator(
                "type",
                // An unregistered subclass is named by its serial name, as its descriptor knows no class name.
                mapOf("number" to "#/components/schemas/number", "string" to "#/components/schemas/StringFieldDefinition"),
            ),
            field.discriminator,
        )
        val stringField = field.oneOf!!.map { (it as ReferenceOr.Value).value }.single { it.title == "StringFieldDefinition" }
        assertEquals(listOf("type"), stringField.required)
        assertEquals(
            JsonSchema(type = JsonType.STRING, enum = listOf(GenericElement("string"))),
            (stringField.properties!!.getValue("type") as ReferenceOr.Value).value,
        )
    }

    @Test
    fun `subclasses sharing a serial name keep their own names`() {
        val input = (property("inputs").items as ReferenceOr.Value).value
        assertEquals(mapOf("string" to "#/components/schemas/StringFieldInput"), input.discriminator!!.mapping)
    }

    @Test
    fun `recursive types are referenced`() {
        assertEquals(ReferenceOr.schema("Event"), property("children").items)
    }

    @Test
    fun `a schema can be documented under another name`() {
        assertEquals("UpdateEvent", event.named("UpdateEvent").title)
    }
}
