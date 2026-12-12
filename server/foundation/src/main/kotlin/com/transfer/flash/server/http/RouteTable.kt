package com.transfer.flash.server.http

import io.ktor.server.application.Application
import io.ktor.server.application.pluginOrNull
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.RoutingRoot

/**
 * Every route this application answers, as `METHOD /path` lines, sorted; empty before routing is installed. The contract
 * tests keep the checked-in lists (`docs/protocol-routes.txt` for a hub, `docs/master-routes.txt` for the master console)
 * equal to it, so a route cannot be added without being written down.
 */
fun Application.routeTable(): List<String> {
    val root = pluginOrNull(RoutingRoot) ?: return emptyList()
    val out = sortedSetOf<String>()
    fun walk(route: RoutingNode, path: String) {
        val selector = route.selector
        val here = when (selector) {
            is HttpMethodRouteSelector -> path
            else -> path + selector.toString().let { if (it.isEmpty() || it == "/" || it == "<slash>" || it == "/<slash>" || it.startsWith("(")) "" else if (it.startsWith("/")) it else "/$it" }
        }
        if (selector is HttpMethodRouteSelector) out += "${selector.method.value} ${path.ifEmpty { "/" }}"
        route.children.forEach { walk(it, here) }
    }
    walk(root, "")
    return out.toList()
}
