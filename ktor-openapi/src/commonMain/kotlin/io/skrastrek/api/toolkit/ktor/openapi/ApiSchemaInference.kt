package io.skrastrek.api.toolkit.ktor.openapi

import io.ktor.openapi.GenericElement
import io.ktor.openapi.JsonSchema
import io.ktor.openapi.JsonSchemaDiscriminator
import io.ktor.openapi.JsonSchemaInference
import io.ktor.openapi.JsonType
import io.ktor.openapi.ReferenceOr
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.capturedKClass
import kotlinx.serialization.descriptors.nonNullOriginal
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.modules.EmptySerializersModule
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.serializer
import kotlin.reflect.KType

/** Documents the type of [serializer] as the component schema [name], e.g. `PutDeviceTokenRequest` as `PutDeviceToken`. */
class ApiSchema(
    val name: String,
    val serializer: KSerializer<*>,
)

/**
 * Infers JSON schemas from kotlinx.serialization descriptors as the API documents them:
 *
 * - Every class, sealed type and enum is a component schema, referenced by `$ref`. It is named by its [ApiSchema], or
 *   else by [schemaName] of its simple name. The schema's title carries the name, which Ktor's OpenAPI generation collects into
 *   `components/schemas`.
 * - A sealed type is a `oneOf` its subclasses with a discriminator mapping; each subclass gets the discriminator as a
 *   required property with its single value.
 * - A property is required unless it is optional or nullable. Nullable properties are not typed as null: the API
 *   omits nulls (`explicitNulls = false`), so they are simply not required.
 * - Value classes are their underlying value. Maps are objects.
 * - The `io.ktor.openapi.JsonSchema` constraint annotations on properties apply: [JsonSchema.Format],
 *   [JsonSchema.MinLength], [JsonSchema.MaxLength], [JsonSchema.Pattern], [JsonSchema.Minimum],
 *   [JsonSchema.Maximum], [JsonSchema.MinItems], [JsonSchema.MaxItems] and [JsonSchema.Description].
 *
 * Unlike Ktor's `KotlinxSerializerJsonSchemaInference`, this names schemas freely, gives enums a component schema
 * and keeps optional properties free of `null`, so the clients generated from the document keep their types.
 */
@OptIn(ExperimentalSerializationApi::class)
class ApiSchemaInference(
    schemas: List<ApiSchema>,
    private val module: SerializersModule = EmptySerializersModule(),
    private val schemaName: (simpleName: String) -> String = { it },
) : JsonSchemaInference {
    // By descriptor first: sealed subclasses of different parents may share a serial name, such as "string".
    private val namesByDescriptor = schemas.associate { it.serializer.descriptor to it.name }
    private val namesBySerialName =
        schemas
            .groupBy { it.serializer.descriptor.serialName }
            .filterValues { it.map(ApiSchema::name).distinct().size == 1 }
            .mapValues { (_, schemas) -> schemas.first().name }

    override fun buildSchema(type: KType): JsonSchema =
        when (val schema = schemaOf(module.serializer(type).descriptor, visiting = mutableSetOf())) {
            is ReferenceOr.Value -> schema.value

            // Only a type that is being visited is referenced, and none is at the top.
            is ReferenceOr.Reference -> error("Unexpected reference ${schema.ref} at the top of $type.")
        }

    private fun nameOf(descriptor: SerialDescriptor): String =
        namesByDescriptor[descriptor.nonNullOriginal]
            ?: namesBySerialName[descriptor.nonNullSerialName]
            ?: schemaName(descriptor.nonNullSerialName.substringAfterLast('.'))

    private fun schemaOf(
        descriptor: SerialDescriptor,
        visiting: MutableSet<String>,
        annotations: List<Annotation> = emptyList(),
    ): ReferenceOr<JsonSchema> {
        if (descriptor.isInline) return schemaOf(descriptor.getElementDescriptor(0), visiting, annotations)
        return when (descriptor.kind) {
            StructureKind.CLASS, StructureKind.OBJECT -> {
                named(descriptor, visiting) { objectSchema(descriptor, it, visiting) }
            }

            PolymorphicKind.SEALED -> {
                named(descriptor, visiting) { sealedSchema(descriptor, it, visiting) }
            }

            SerialKind.ENUM -> {
                named(descriptor, visiting) { name ->
                    JsonSchema(
                        type = JsonType.STRING,
                        title = name,
                        enum = List(descriptor.elementsCount) { GenericElement(descriptor.getElementName(it)) },
                    )
                }
            }

            StructureKind.LIST -> {
                value(JsonSchema(type = JsonType.ARRAY, items = schemaOf(descriptor.getElementDescriptor(0), visiting)), annotations)
            }

            PrimitiveKind.STRING, PrimitiveKind.CHAR -> {
                value(JsonSchema(type = JsonType.STRING), annotations)
            }

            PrimitiveKind.BOOLEAN -> {
                value(JsonSchema(type = JsonType.BOOLEAN), annotations)
            }

            PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT, PrimitiveKind.LONG -> {
                value(JsonSchema(type = JsonType.INTEGER), annotations)
            }

            PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE -> {
                value(JsonSchema(type = JsonType.NUMBER), annotations)
            }

            SerialKind.CONTEXTUAL -> {
                descriptor.capturedKClass
                    ?.let { module.getContextual(it)?.descriptor }
                    ?.let { schemaOf(it, visiting, annotations) }
                    ?: value(JsonSchema(type = JsonType.OBJECT), annotations)
            }

            StructureKind.MAP, PolymorphicKind.OPEN -> {
                value(JsonSchema(type = JsonType.OBJECT), annotations)
            }
        }
    }

    /** A named schema, or a reference to it while it is being built, so that recursive types end. */
    private fun named(
        descriptor: SerialDescriptor,
        visiting: MutableSet<String>,
        build: (name: String) -> JsonSchema,
    ): ReferenceOr<JsonSchema> {
        val name = nameOf(descriptor)
        if (!visiting.add(name)) return ReferenceOr.schema(name)
        try {
            return ReferenceOr.Value(build(name))
        } finally {
            visiting.remove(name)
        }
    }

    private fun objectSchema(
        descriptor: SerialDescriptor,
        name: String,
        visiting: MutableSet<String>,
        discriminator: Pair<String, String>? = null,
    ): JsonSchema {
        val properties = linkedMapOf<String, ReferenceOr<JsonSchema>>()
        val required = mutableListOf<String>()
        discriminator?.let { (property, value) ->
            properties[property] = ReferenceOr.Value(JsonSchema(type = JsonType.STRING, enum = listOf(GenericElement(value))))
            required += property
        }
        for (i in 0 until descriptor.elementsCount) {
            val property = descriptor.getElementName(i)
            if (property == discriminator?.first) continue
            val elementDescriptor = descriptor.getElementDescriptor(i)
            if (!descriptor.isElementOptional(i) && !elementDescriptor.isNullable) required += property
            properties[property] = schemaOf(elementDescriptor, visiting, descriptor.getElementAnnotations(i))
        }
        return JsonSchema(
            type = JsonType.OBJECT,
            title = name,
            required = required.takeIf { it.isNotEmpty() },
            properties = properties,
        )
    }

    private fun sealedSchema(
        descriptor: SerialDescriptor,
        name: String,
        visiting: MutableSet<String>,
    ): JsonSchema {
        // A sealed descriptor's elements are the discriminator and a descriptor of the subclasses, named by their
        // discriminator values.
        val property =
            descriptor.annotations
                .filterIsInstance<JsonClassDiscriminator>()
                .firstOrNull()
                ?.discriminator
                ?: descriptor.getElementName(0)
        val subclasses = descriptor.getElementDescriptor(1)
        val mapping = linkedMapOf<String, String>()
        val oneOf =
            List(subclasses.elementsCount) { i ->
                val value = subclasses.getElementName(i)
                val subclass = subclasses.getElementDescriptor(i)
                val subclassName = nameOf(subclass)
                mapping[value] = "#/components/schemas/$subclassName"
                named(subclass, visiting) { objectSchema(subclass, it, visiting, discriminator = property to value) }
            }
        return JsonSchema(title = name, oneOf = oneOf, discriminator = JsonSchemaDiscriminator(property, mapping))
    }

    /** An unnamed schema with the constraints of [annotations] that apply to its type. */
    private fun value(
        schema: JsonSchema,
        annotations: List<Annotation>,
    ): ReferenceOr<JsonSchema> {
        var constrained = schema
        for (annotation in annotations) {
            constrained =
                when {
                    annotation is JsonSchema.Description -> {
                        constrained.copy(description = annotation.value)
                    }

                    schema.type == JsonType.STRING -> {
                        when (annotation) {
                            is JsonSchema.Format -> constrained.copy(format = annotation.value)
                            is JsonSchema.MinLength -> constrained.copy(minLength = annotation.value)
                            is JsonSchema.MaxLength -> constrained.copy(maxLength = annotation.value)
                            is JsonSchema.Pattern -> constrained.copy(pattern = annotation.value)
                            else -> constrained
                        }
                    }

                    schema.type == JsonType.INTEGER || schema.type == JsonType.NUMBER -> {
                        when (annotation) {
                            is JsonSchema.Minimum -> constrained.copy(minimum = annotation.value)
                            is JsonSchema.Maximum -> constrained.copy(maximum = annotation.value)
                            else -> constrained
                        }
                    }

                    schema.type == JsonType.ARRAY -> {
                        when (annotation) {
                            is JsonSchema.MinItems -> constrained.copy(minItems = annotation.value)
                            is JsonSchema.MaxItems -> constrained.copy(maxItems = annotation.value)
                            else -> constrained
                        }
                    }

                    else -> {
                        constrained
                    }
                }
        }
        return ReferenceOr.Value(constrained)
    }
}

/** This schema documented under the component name [name] instead, e.g. a create request reused for updates. */
fun JsonSchema.named(name: String): JsonSchema = copy(title = name)

private val SerialDescriptor.nonNullSerialName get() = serialName.removeSuffix("?")
