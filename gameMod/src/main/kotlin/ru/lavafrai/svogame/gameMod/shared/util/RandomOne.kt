package ru.lavafrai.svogame.gameMod.shared.util

fun <T> randomOne(vararg args: T): T {
    return args.random()
}