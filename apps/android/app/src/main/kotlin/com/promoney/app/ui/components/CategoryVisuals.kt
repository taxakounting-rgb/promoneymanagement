package com.promoney.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Work
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.promoney.app.ui.theme.Tint
import com.promoney.app.ui.theme.Tints
import com.promoney.app.ui.theme.tint

/** Icon + colour for a category (matched on its name, so user-created categories get sensible art too). */
data class CategoryVisual(val icon: ImageVector, val pick: Tints.(Boolean) -> Tint)

fun categoryVisual(name: String?, kind: String = "expense"): CategoryVisual {
    val n = name.orEmpty().lowercase()
    fun has(vararg k: String) = k.any { it in n }
    return when {
        kind.startsWith("transfer") -> CategoryVisual(Icons.AutoMirrored.Filled.CompareArrows) { blue(it) }
        kind == "refund" -> CategoryVisual(Icons.AutoMirrored.Filled.Undo) { green(it) }
        kind.startsWith("adjustment") -> CategoryVisual(Icons.Filled.Tune) { blue(it) }
        has("grocer") -> CategoryVisual(Icons.Filled.ShoppingCart) { red(it) }
        has("food", "dining", "restaurant", "meal") -> CategoryVisual(Icons.Filled.Restaurant) { red(it) }
        has("bill", "utilit", "electric", "gas", "water", "internet", "mobile") -> CategoryVisual(Icons.Filled.ElectricBolt) { blue(it) }
        has("rent", "home", "house") -> CategoryVisual(Icons.Filled.Home) { blue(it) }
        has("shop", "cloth") -> CategoryVisual(if (has("cloth")) Icons.Filled.Checkroom else Icons.Filled.ShoppingBag) { pink(it) }
        has("transport", "fuel", "petrol", "car", "ride", "taxi") -> CategoryVisual(Icons.Filled.DirectionsCar) { amber(it) }
        has("travel", "flight", "trip") -> CategoryVisual(Icons.Filled.Flight) { amber(it) }
        has("health", "medic", "doctor", "pharm") -> CategoryVisual(Icons.Filled.LocalHospital) { green(it) }
        has("fun", "entertain", "movie", "leisure") -> CategoryVisual(Icons.Filled.Movie) { violet(it) }
        has("educat", "school", "fee") -> CategoryVisual(Icons.Filled.School) { violet(it) }
        has("salary", "wage", "work", "business", "freelance") -> CategoryVisual(Icons.Filled.Work) { amber(it) }
        has("gift") -> CategoryVisual(Icons.Filled.CardGiftcard) { if (kind == "income") green(it) else pink(it) }
        has("invest", "profit", "dividend", "return") -> CategoryVisual(Icons.Filled.TrendingUp) { green(it) }
        has("charity", "zakat", "sadaq", "donat") -> CategoryVisual(Icons.Filled.Favorite) { pink(it) }
        has("subscri", "software") -> CategoryVisual(Icons.Filled.SmartToy) { violet(it) }
        has("tax", "insur", "loan", "emi", "debt") -> CategoryVisual(Icons.AutoMirrored.Filled.ReceiptLong) { blue(it) }
        kind == "income" -> CategoryVisual(Icons.Filled.Payments) { green(it) }
        name == null -> CategoryVisual(Icons.Filled.AccountBalanceWallet) { blue(it) }
        else -> CategoryVisual(Icons.Filled.Category) { blue(it) }
    }
}

@Composable
fun CategoryVisual.tint(): Tint = tint(pick)
