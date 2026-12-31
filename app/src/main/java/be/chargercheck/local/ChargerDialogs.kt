package be.chargercheck.local

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

/** Kies een lader uit de lijst of voeg er een toe. */
fun Context.pickCharger(onPick: (Charger) -> Unit) {
    val chargers = Hub.store.chargers
    if (chargers.isEmpty()) return editCharger(null, onPick)
    choose("Kies een lader", chargers.map { it.name } + "Nieuwe lader toevoegen") { i ->
        if (i < chargers.size) onPick(chargers[i]) else editCharger(null, onPick)
    }
}

fun Context.editCharger(existing: Charger?, onDone: (Charger) -> Unit) {
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(4), dp(20), 0)
    }
    fun input(label: String, value: String?, type: Int = InputType.TYPE_CLASS_TEXT): EditText {
        form.addText(label, 14f, top = 8)
        return EditText(this).also {
            it.inputType = type
            it.setSingleLine()
            it.setText(value ?: "")
            it.contentDescription = label
            form.addView(it)
        }
    }

    val name = input("Naam", existing?.name)
    form.addText("Soort", 14f, top = 8)
    var category = existing?.category ?: Category.WALL
    val kind = form.addText(category.label, 17f, R.color.accent)
    kind.setPadding(0, dp(12), 0, dp(12))
    kind.setOnClickListener {
        choose("Soort lader", Category.values().map { it.label }) {
            category = Category.values()[it]
            kind.text = category.label
        }
    }
    val watts = input("Opgegeven vermogen in W (mag leeg)", existing?.watts?.let { number(it, 0) }, InputType.TYPE_CLASS_NUMBER)
    val ports = input("Poorten, met komma's (bv. C1, C2, A)", existing?.ports?.joinToString(", "))
    val capacity = input("Capaciteit in mAh (alleen powerbank)", existing?.powerbankMah?.toString(), InputType.TYPE_CLASS_NUMBER)

    val builder = AlertDialog.Builder(this)
        .setTitle(if (existing == null) "Nieuwe lader" else "Lader bewerken")
        .setView(ScrollView(this).apply { addView(form) })
        .setPositiveButton("Opslaan", null)
        .setNegativeButton("Annuleren", null)
    val dialog = builder.create()
    // Naast het venster tikken mag het ingevulde niet wissen.
    dialog.setCanceledOnTouchOutside(false)
    if (existing == null) dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    dialog.setOnShowListener {
        // Eigen klikactie, zodat het venster openblijft zolang de naam ontbreekt.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val newName = name.text.toString().trim()
            val taken = Hub.store.chargers.any { it !== existing && it.name.equals(newName, ignoreCase = true) }
            if (newName.isEmpty() || taken) {
                name.error = if (taken) "Deze naam bestaat al" else "Vul een naam in"
                name.requestFocus()
                return@setOnClickListener
            }
            val charger = existing ?: Charger("l${System.currentTimeMillis()}", "").also { Hub.store.chargers.add(it) }
            charger.name = newName
            charger.category = category
            charger.watts = watts.text.toString().toDoubleOrNull()?.takeIf { it > 0 }
            charger.ports = ports.text.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            charger.powerbankMah = capacity.text.toString().toIntOrNull()?.takeIf { it > 0 }
            Hub.store.saveChargers()
            dialog.dismiss()
            onDone(charger)
        }
    }
    dialog.show()
    if (existing == null) name.requestFocus()
}
