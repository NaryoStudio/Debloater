package com.naryo.debloater

// Android includes single-segment system package names such as android and oplus.
internal val packageNamePattern = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*")
