package ru.lavafrai.svogame.gameMod.util

fun <T> randomOne(vararg args: T): T {
    return args.random()
}