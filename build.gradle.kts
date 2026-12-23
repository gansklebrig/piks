plugins {
    id("com.android.application") version "9.4.0" apply false
    // Kotlin ist in AGP 9 eingebaut; diese Zeile legt nur die Kotlin-Version fest
    // (2.3+ wird für Java 25 benötigt).
    id("org.jetbrains.kotlin.android") version "2.3.21" apply false
}
