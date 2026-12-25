package com.isa.framextv.core.align

import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Simulated rooms: a crooked picture on a bare wall, photographed by hand from a few spots. */
class WallFinderTest {
    private val w = 3840.0
    private val h = 2160.0
    private val marks = (0..4).flatMap { i -> (0..2).map { j -> Pt(w * (0.1 + 0.2 * i), h * (0.1 + 0.4 * j)) } }

    /** Where the picture lands on the wall, in metres: 2.6 wide, spoiled like by a projector that is turned by a few degrees. */
    private val truth = PlaneMap.fit(
        listOf(Pt(0.0, 0.0), Pt(w, 0.0), Pt(0.0, h), Pt(w, h)),
        listOf(Pt(-1.32, -0.77), Pt(1.29, -0.72), Pt(-1.30, 0.73), Pt(1.27, 0.71)),
    )!!

    /** A photo from ([x], [y], [z]) metres (z away from the wall), aimed near the middle, with [noise] pixels of error. */
    private fun photo(x: Double, y: Double, z: Double, roll: Double, noise: Double, random: Random, told: Double = 1.0): WallPhoto {
        val f = 3000.0
        val yaw = Math.atan2(-x, z) + 0.03
        val pitch = Math.atan2(-y, hypot(x, z)) - 0.02
        val seen = marks.map { p ->
            val q = truth.map(p)!!
            val dx = q.x - x; val dy = q.y - y
            val x1 = dx * cos(yaw) - z * sin(yaw); val z1 = dx * sin(yaw) + z * cos(yaw)
            val y2 = dy * cos(pitch) - z1 * sin(pitch); val z2 = dy * sin(pitch) + z1 * cos(pitch)
            val x3 = x1 * cos(roll) - y2 * sin(roll); val y3 = x1 * sin(roll) + y2 * cos(roll)
            Pt(f * x3 / z2 + random.nextGaussian() * noise, f * y3 / z2 + random.nextGaussian() * noise)
        }
        return WallPhoto(marks, seen, f * told)
    }

    private fun room(random: Random, count: Int, noise: Double, told: Double = 1.0) = listOf(
        photo(-1.3, -0.1, 2.8, 0.03, noise, random, told),
        photo(1.4, 0.1, 2.7, -0.04, noise, random, told),
        photo(0.1, 0.7, 2.9, 0.02, noise, random, told),
    ).take(count)

    /** The largest error of a corner of the straightened picture, as a part of its width, and any size or turn taken out. */
    private fun error(found: PlaneMap): Double {
        val corners = listOf(Pt(0.0, 0.0), Pt(w, 0.0), Pt(0.0, h), Pt(w, h))
        val a = corners.map { found.map(it)!! }
        val b = corners.map { truth.map(it)!! }
        val ax = a.sumOf { it.x } / 4; val ay = a.sumOf { it.y } / 4
        val bx = b.sumOf { it.x } / 4; val by = b.sumOf { it.y } / 4
        var c = 0.0; var s = 0.0; var n = 0.0
        for (i in 0..3) {
            val px = a[i].x - ax; val py = a[i].y - ay; val qx = b[i].x - bx; val qy = b[i].y - by
            c += px * qx + py * qy; s += px * qy - py * qx; n += px * px + py * py
        }
        c /= n; s /= n
        return (0..3).maxOf { i ->
            val px = a[i].x - ax; val py = a[i].y - ay
            hypot(c * px - s * py - (b[i].x - bx), s * px + c * py - (b[i].y - by))
        } / 2.6
    }

    private fun wall(photos: List<WallPhoto>): PlaneMap {
        val r = WallFinder.find(photos)
        assertTrue("$r", r is WallFinder.Result.Found)
        return (r as WallFinder.Result.Found).wall
    }

    @Test
    fun threePerfectPhotosGiveTheTrueShape() = assertEquals(0.0, error(wall(room(Random(1), 3, 0.0))), 1e-4)

    @Test
    fun threeRealisticPhotosAreCloseEnough() {
        val errors = (1..40).map { error(wall(room(Random(it.toLong()), 3, 1.0))) }.sorted()
        println("3 photos, 1 px: middle ${errors[20]}, worst ${errors.last()}")
        assertTrue("${errors.last()}", errors.last() < 0.01)
    }

    @Test
    fun aSlightlyWrongFocalLengthDoesLittleHarm() {
        val errors = listOf(0.97, 1.03).map { error(wall(room(Random(3), 3, 0.5, it))) }
        println("focal 3 % off: $errors")
        assertTrue("$errors", errors.all { it < 0.015 })
    }

    @Test
    fun twoPhotosAreNotEnough() = assertTrue(WallFinder.find(room(Random(1), 2, 0.0)) is WallFinder.Result.Failed)

    @Test
    fun aPhotoOfAnotherPictureIsNoticed() {
        val good = room(Random(1), 3, 0.5)
        val moved = WallPhoto(marks, good[2].photo.mapIndexed { i, p -> if (i % 5 == 0) Pt(p.x + 90, p.y) else p }, good[2].focal)
        val r = WallFinder.find(listOf(good[0], good[1], moved))
        assertTrue("$r", r !is WallFinder.Result.Found)
    }

    @Test
    fun threePhotosFromOneSpotAreNotAccepted() {
        for (seed in 1..20) {
            val random = Random(seed.toLong())
            val r = WallFinder.find(List(3) { photo(0.2, 0.1, 2.8, 0.01 * it, 0.5, random) })
            assertTrue("$seed $r", r !is WallFinder.Result.Found)
        }
    }

    @Test
    fun theMiddleLineEndsUpVertical() {
        val wall = wall(room(Random(1), 3, 0.0))
        val top = wall.map(Pt(w / 2, h * 0.1))!!; val bottom = wall.map(Pt(w / 2, h * 0.9))!!
        assertTrue(abs(top.x - bottom.x) < 1e-6 && bottom.y > top.y)
        assertTrue(wall.map(Pt(w, h / 2))!!.x > wall.map(Pt(0.0, h / 2))!!.x)
    }
}
