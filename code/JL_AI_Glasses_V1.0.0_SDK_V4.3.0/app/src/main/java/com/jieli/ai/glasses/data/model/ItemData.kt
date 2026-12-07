/**
 * Des:
 * author: Bob
 * date: 2026/05/27
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.data.model

data class ItemData<K, V>(
    var id: Int = 0,
    var obj: Any? = null,
    var k: K? = null,
    var v: V? = null,
)
