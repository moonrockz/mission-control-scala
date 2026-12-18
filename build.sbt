ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "io.github.moonrockz"
ThisBuild / version := "0.1.0-SNAPSHOT"

val kyoVersion = "1.0.0-RC7"

lazy val root = project
  .in(file("."))
  .settings(
    name := "mission-control-scala",
    publish / skip := true,
    Compile / run / fork := true,
    Compile / mainClass := Some("moonrockz.missioncontrol.Main"),
    Test / fork := true,
    Test / testFrameworks += new TestFramework("kyo.test.runner.SbtFramework"),
    // Kyo RC7 emits an unused @nowarn from inline expansions under Scala 3.9.0.
    scalacOptions ++= Seq(
      "-deprecation",
      "-unchecked",
      "-Wunused:all",
      "-Wconf:msg=@nowarn annotation does not suppress any warnings:s",
      "-Werror"
    ),
    excludeDependencies += ExclusionRule(organization = "org.openjdk.jmh"),
    libraryDependencies ++= Seq(
      "io.getkyo" %% "kyo-core" % kyoVersion,
      "org.eclipse.rdf4j" % "rdf4j-rio-turtle" % "5.2.2",
      "org.slf4j" % "slf4j-nop" % "2.0.17",
      "com.lihaoyi" %% "ujson" % "4.3.2",
      "io.getkyo" %% "kyo-test-runner" % kyoVersion % Test,
      "io.cucumber" %% "cucumber-scala" % "8.39.8" % Test
    )
  )

// Keep the runtime jars separate so RDF parsers retain their service registrations.
lazy val runtimeJars = taskKey[Seq[File]]("Collect JVM runtime libraries")
runtimeJars := Def.uncached {
  val converter = fileConverter.value
  val jars = (Runtime / externalDependencyClasspath).value.map(a => converter.toPath(a.data).toFile)
  require(jars.forall(_.isFile) && jars.map(_.getName).distinct.size == jars.size)
  jars
}
Compile / packageBin / packageOptions += Package.ManifestAttributes(
  "Class-Path" -> runtimeJars.value.map(f => "lib/" + f.getName).mkString(" ")
)
lazy val stage = taskKey[Unit]("Stage the local CLI under target/mission-control")
stage := Def.uncached {
  val output = baseDirectory.value / "target" / "mission-control"
  val runtime = runtimeJars.value
  val jar = fileConverter.value.toPath((Compile / packageBin).value).toFile
  IO.createDirectory(output / "lib")
  runtime.foreach(f => IO.copyFile(f, output / "lib" / f.getName))
  IO.copyFile(jar, output / "mission-control.jar")
}
