package com.draftbench.tools.pdf

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDNonTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDPushButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream

/**
 * Feature 16 — PDF Form Filling.
 *
 * Reads AcroForm fields, lets them be filled, and writes the result back either
 * still-editable or flattened.
 *
 * XFA forms — the XML-based kind LiveCycle produced — are detected and refused
 * rather than half-handled: their real content lives in an XML stream that the
 * AcroForm fields only shadow, so filling the shadow produces a file that looks
 * right in some readers and empty in others.
 */
object PdfForms {

    enum class Kind { TEXT, CHECKBOX, RADIO, CHOICE, BUTTON, UNKNOWN }

    data class Field(
        val name: String,
        val label: String,
        val kind: Kind,
        val value: String,
        val options: List<String>,
        val readOnly: Boolean,
        val required: Boolean,
    )

    data class FormInfo(
        val fields: List<Field>,
        val isXfa: Boolean,
        val hasForm: Boolean,
    )

    suspend fun read(context: Context, uri: Uri, password: String?): FormInfo =
        withContext(Dispatchers.IO) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Cannot read that file")

            PDDocument.load(bytes, password ?: "").use { doc ->
                val form = doc.documentCatalog.acroForm
                    ?: return@use FormInfo(emptyList(), isXfa = false, hasForm = false)

                if (form.xfa != null) {
                    return@use FormInfo(emptyList(), isXfa = true, hasForm = true)
                }

                val collected = mutableListOf<Field>()
                form.fields.forEach { collect(it, collected) }
                FormInfo(collected, isXfa = false, hasForm = collected.isNotEmpty())
            }
        }

    private fun collect(field: PDField, out: MutableList<Field>) {
        if (field is PDNonTerminalField) {
            // A group node holds no value of its own; its children are the fields.
            field.children.forEach { collect(it, out) }
            return
        }

        val kind = when (field) {
            is PDTextField -> Kind.TEXT
            is PDCheckBox -> Kind.CHECKBOX
            is PDRadioButton -> Kind.RADIO
            is PDChoice -> Kind.CHOICE
            is PDPushButton -> Kind.BUTTON
            else -> Kind.UNKNOWN
        }
        if (kind == Kind.BUTTON) return // nothing to fill on a button

        val options = when (field) {
            is PDRadioButton -> runCatching { field.onValues.toList() }.getOrDefault(emptyList())
            is PDChoice -> runCatching { field.options.toList() }.getOrDefault(emptyList())
            is PDCheckBox -> listOf(runCatching { field.onValue }.getOrDefault("Yes"))
            else -> emptyList()
        }

        out += Field(
            name = field.fullyQualifiedName,
            // The partial name is what the form author typed; it reads better than
            // the dotted path when the form is nested.
            label = field.partialName?.takeIf { it.isNotBlank() } ?: field.fullyQualifiedName,
            kind = kind,
            value = runCatching { field.valueAsString }.getOrDefault(""),
            options = options,
            readOnly = field.isReadOnly,
            required = field.isRequired,
        )
    }

    suspend fun fill(
        context: Context,
        uri: Uri,
        password: String?,
        values: Map<String, String>,
        flatten: Boolean,
        output: OutputStream,
    ): Int = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Cannot read that file")

        PDDocument.load(bytes, password ?: "").use { doc ->
            val form = doc.documentCatalog.acroForm ?: error("This PDF has no form fields")
            check(form.xfa == null) { "This is an XFA form, which Draftbench cannot fill" }

            // Without this, filled values exist in the file but stay invisible in
            // most viewers until the field is clicked.
            form.setNeedAppearances(false)

            var written = 0
            values.forEach { (name, value) ->
                val field = form.getField(name) ?: return@forEach
                if (field.isReadOnly) return@forEach
                runCatching {
                    when (field) {
                        is PDCheckBox -> if (value.isTruthy()) field.check() else field.unCheck()
                        is PDRadioButton -> if (value.isNotBlank()) field.value = value
                        // A listbox can hold several selections, so getValue() is a
                        // List and the synthesised property will not take a String.
                        is PDChoice -> if (value.isNotBlank()) field.setValue(value)
                        is PDTextField -> field.value = value
                        else -> field.setValue(value)
                    }
                    written++
                }
            }

            if (flatten) form.flatten()
            doc.save(output)
            written
        }
    }

    private fun String.isTruthy(): Boolean =
        equals("true", true) || equals("yes", true) || equals("on", true) || this == "1"
}
