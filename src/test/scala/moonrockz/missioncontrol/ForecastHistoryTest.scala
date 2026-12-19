package moonrockz.missioncontrol

import java.nio.file.{Files, Path}
import kyo.AllowUnsafe.embrace.danger
import kyo.Sync
import kyo.test.*
import scala.jdk.CollectionConverters.*
import scala.util.Using

class ForecastHistoryTest extends Test[Any]:
  private val example = Path.of("examples/account")

  private class Fixture(val home: Path):
    val root = home.resolve("work")
    val store = home.resolve("saved")
    val log = store.resolve("events.jsonl")
    val rules = root.resolve(".mission-control/impact/publishing.ttl")
    val left = root.resolve("scenarios/all-accounts.yaml")
    val right = root.resolve("scenarios/publishing-only.yaml")
    val original = Files.readString(rules)

    def cmd(args: String*) = Sync.Unsafe.evalOrThrow(Main.execute(args.toList :+ "--json"))
    def save(where: Path = store) =
      cmd("save", root.toString, left.toString, right.toString, where.toString)
    def assess() = cmd("reassess", root.toString, store.toString)
    def reopen(n: Int) = cmd("reopen", store.toString, n.toString)
    def gap(options: String*) =
      val output = cmd((List("gap", store.toString, "1", "urn:demo:import") ++ options)*)
      require(output.status == 0, output.text)
      ujson.read(output.text)
    def history() = cmd("history", store.toString)
    def version(out: Main.Output) =
      require(out.status == 0, out.text)
      ujson.read(out.text)("versions")(0)
    def supply(result: String, ref: String): Unit =
      Files.writeString(
        rules,
        original +
          s"""\ndemo:import mc:outcome "$result" ; mc:revision "sample-2" ; mc:evidence demo:$ref .\n"""
      )

  private def fixture[A](body: Fixture => A): A =
    val home = Files.createTempDirectory("forecast-")
    try
      Using.resource(Files.walk(example)) { paths =>
        paths.iterator.asScala.foreach { file =>
          val dest = home.resolve("work").resolve(example.relativize(file))
          if Files.isDirectory(file) then Files.createDirectories(dest) else Files.copy(file, dest)
        }
      }
      body(new Fixture(home))
    finally
      Using.resource(Files.walk(home)) { paths =>
        paths.iterator.asScala.toVector.reverse.foreach(p => Files.delete(p))
      }

  "Inspect a saved gap" - {
    "use shared sources for previews and reassessment while keeping history outside them" in {
      fixture { f =>
        val shared =
          Files.move(f.root.resolve(".mission-control/dictionary"), f.home.resolve("external"))
        val arg = s"local=$shared"
        def saveTo(path: Path) = f.cmd(
          "save",
          f.root.toString,
          f.left.toString,
          f.right.toString,
          path.toString,
          "--dictionary",
          arg
        )
        val bad = shared.resolve("saved")
        assert(saveTo(bad).status == 1 && Files.notExists(bad))
        assert(saveTo(f.store).status == 0)
        def reassess = f.cmd("reassess", f.root.toString, f.store.toString, "--dictionary", arg)
        assert(reassess.status == 0 && f.reopen(2).status != 0)
        Files.writeString(shared.resolve("more.ttl"), "<urn:test:c> <urn:test:p> <urn:test:d> .")
        val gap = f.gap("--workspace", f.root.toString, "--compare", "--dictionary", arg)
        assert(gap.render().contains("reassess"))
        assert(reassess.status == 0 && f.reopen(2).status == 0)
        assert(f.cmd("reopen", f.store.toString, "--dictionary", arg).status == 2)
      }
    }
    "show every role and its exact sources, keeping multiple people and repeated declarations" in {
      fixture { f =>
        val extra = f.root.resolve(".mission-control/impact/extra.ttl")
        Files.writeString(
          extra,
          """@prefix mc: <https://moonrockz.github.io/mission-control#> .
          |@prefix demo: <urn:demo:> .
          |demo:import mc:responsible demo:publishing-team, demo:backup .
          |""".stripMargin
        )
        val original = f.version(f.save())
        Files.delete(extra)
        val gap = f.gap()
        assert(gap("selected").str == "urn:demo:import")
        assert(gap("subject")("source").str == "kb/routes.md#route-2")
        val raci = gap("roles")
        val team = raci("Responsible")("assignments")
        assert(
          team.arr.map(_("agent").str).toList == List("urn:demo:backup", "urn:demo:publishing-team")
        )
        val sources =
          List(".mission-control/impact/extra.ttl", ".mission-control/impact/publishing.ttl")
        assert(team(0)("sources").arr.map(_.str).toList == sources.take(1))
        assert(team(1)("sources").arr.map(_.str).toList == sources)
        for (role, agent) <- List(
            "Accountable" -> "product-owner",
            "Consulted" -> "support",
            "Informed" -> "authors"
          )
        do
          val assignment = raci(role)("assignments")(0)
          assert(assignment("agent").str == "urn:demo:" + agent)
          assert(assignment("sources").arr.map(_.str).toList == sources.drop(1))
        assert(gap("alternatives").arr.size == 2)
        assert(!gap.obj.contains("plan"))
        assert(f.gap("--compare")("plan") == original("plan"))
      }
    }
    "retain the original vacancy while previewing a new result without writing" in {
      fixture { f =>
        Files.writeString(f.rules, f.original.replace("mc:responsible demo:publishing-team ;", ""))
        val saved = f.version(f.save())
        val before = Files.readString(f.log)
        val compact = f.gap()
        assert(compact("roles")("Responsible")("vacant").bool)
        assert(compact("roles")("Responsible")("assignments").arr.isEmpty)
        f.supply("passed", "retry")
        val returned = f.gap("--workspace", f.root.toString, "--compare")
        assert(returned("version").num == 1)
        assert(returned("plan") == saved("plan"))
        assert(returned("roles") == compact("roles"))
        assert(returned("selected") == compact("selected"))
        assert(returned("reason").str == "No observed result")
        assert(returned("notices").render().contains("Passed at sample-2"))
        assert(returned("notices").render().contains("Assignments changed for Responsible"))
        assert(returned("notices").render().contains("reassess"))
        assert(Files.readString(f.log) == before)
        assert(f.version(f.assess())("version").num == 2)
        Files.delete(f.rules)
        val pinned = f.gap("--compare")
        assert(pinned("latestVersion").num == 2)
        assert(pinned("notices").render().contains("Saved version 2"))
        assert(pinned("plan") == saved("plan"))
        assert(f.cmd("gap", f.store.toString, "2", "urn:demo:import").status == 1)
      }
    }
    "explain a failed check and handle scope changes or unavailable workspace data" in {
      fixture { f =>
        f.supply("failed", "attempt")
        val saved = f.version(f.save())
        assert(f.gap()("reason").str.contains("Failed at sample-2"))
        val planning = f.root.resolve(".mission-control/impact/planning.ttl")
        Files.writeString(planning, Files.readString(planning).replace(", demo:import", ""))
        assert(
          f.gap("--workspace", f.root.toString)("notices").render().contains("no longer in scope")
        )
        Files.writeString(planning, "not valid Turtle")
        val offline = f.gap("--workspace", f.root.toString, "--compare")
        assert(offline("notices").render().contains("Workspace unavailable"))
        assert(offline("plan") == saved("plan"))
      }
    }
    "reject invalid selections without falling back to the latest version or a label" in {
      fixture { f =>
        f.save()
        val original = Files.readString(f.log)
        for (version, id) <- List(
            "0" -> "urn:demo:import",
            "2" -> "urn:demo:import",
            "1" -> "Import job",
            "1" -> "urn:demo:editor",
            "1" -> "urn:demo:read"
          )
        do assert(f.cmd("gap", f.store.toString, version, id).status == 1)
        assert(f.cmd("gap", f.store.toString, "1", "urn:demo:import", "--unknown").status == 2)
        assert(Files.readString(f.log) == original)
      }
    }
  }

  "Saved forecasts" - {
    "preserve both saved alternatives, a failure, a passing retry and withdrawn evidence" in {
      fixture { f =>
        val saved = f.save()
        val first = f.version(saved)
        assert(first("coverage") == ujson.Obj("routes" -> 2, "observed" -> 1, "passed" -> 1))
        Files.writeString(f.left, "discarded edit")
        Files.delete(f.right)
        val initial = Files.readString(f.log)
        assert(f.assess() == saved)
        assert(Files.readString(f.log) == initial)
        f.supply("failed", "failure")
        val failed = f.version(f.assess())
        assert(failed("version").num == 2)
        val failedCards = failed("plan")("baseline")("scorecards")
        assert(failedCards("issues").render().contains("Failed checks"))
        assert(failedCards("verification")("observed").num == 2)
        assert(failedCards("verification")("passed").num == 1)
        assert(failed("coverage") == ujson.Obj("routes" -> 2, "observed" -> 2, "passed" -> 1))
        assert(failed("changes").render().contains("Failed at sample-2"))
        f.supply("passed", "retry")
        val passed = f.version(f.assess())
        assert(passed("coverage") == ujson.Obj("routes" -> 2, "observed" -> 2, "passed" -> 2))
        val retryCards = passed("plan")("baseline")("scorecards")
        assert(retryCards("verification")("total").num == 2)
        assert(retryCards("verification")("passed").num == 2)
        assert(retryCards("verification")("applicable").num == 1)
        assert(
          retryCards("issues").arr.map(_.str).toList == List("Result applicability unconfirmed")
        )
        assert(passed("changes").render().contains("urn:demo:failure"))
        assert(passed("changes").render().contains("urn:demo:retry"))
        Files.writeString(f.rules, f.original)
        val withdrawn = f.version(f.assess())
        assert(withdrawn("changes").render().contains("evidence unavailable"))
        assert(withdrawn("plan") == first("plan"))
        Files.delete(f.rules)
        assert(f.reopen(1) == saved)
        assert(f.version(f.reopen(2)) == failed)
        assert(f.version(f.reopen(3)) == passed)
        assert(f.version(f.cmd("reopen", f.store.toString)) == withdrawn)
        assert(ujson.read(f.history().text)("versions").arr.size == 4)
        assert(f.reopen(5).status == 1)
      }
    }
    "reassess a rule now present in the baseline without claiming verification" in {
      fixture { f =>
        val first = f.save()
        Files.writeString(
          f.rules,
          f.original + "\ndemo:publish mc:requires demo:verifiedIdentity .\n"
        )
        val later = f.version(f.assess())
        assert(later("changes").render().contains("Required -> Unchanged"))
        assert(later("coverage") == f.version(first)("coverage"))
        assert(f.reopen(1) == first)
      }
    }
    "withdraw producer acceptance without changing the saved review or input digests" in {
      fixture { f =>
        val original = f.save()
        val rules = f.root.resolve(".mission-control/impact/evidence.ttl")
        Files.writeString(
          rules,
          Files
            .readString(rules)
            .replace("acceptsProducer demo:reviewer", "acceptsProducer demo:other")
        )
        val later = f.version(f.assess())
        def review(version: ujson.Value) = version("plan")("forecasts")(1)("assessments").arr
          .find(_("subject").str == "urn:demo:draft")
          .get
        val prior = review(f.version(original))
        assert(prior("status").str == "Applies")
        assert(review(later)("status").str == "Reassess")
        assert(review(later)("inputs") == prior("inputs"))
        assert(review(later)("reference") == prior("reference"))
        assert(later("changes").render().contains("Policy does not accept urn:demo:reviewer"))
        assert(f.reopen(1) == original)
        assert(f.version(f.reopen(2)) == later)
      }
    }
    "reject a stale writer and leave the winning record intact" in {
      fixture { f =>
        f.save()
        val old = Sync.Unsafe.evalOrThrow(ForecastStore.load(f.store)).toOption.get
        f.supply("failed", "failure")
        val winner = f.assess()
        val stale =
          Sync.Unsafe.evalOrThrow(ForecastStore.append(f.store, f.root, old.size, old.head))
        assert(stale.left.exists(_.message.contains("changed")))
        assert(f.reopen(2) == winner)
        assert(f.reopen(3).status == 1)
      }
    }
    "never create missing histories on read, overwrite existing directories or save in the workspace" in {
      fixture { f =>
        assert(f.history().status == 1)
        assert(f.assess().status == 1)
        assert(!Files.exists(f.store))
        val inside = f.root.resolve("history")
        assert(f.save(inside).status == 1)
        assert(!Files.exists(inside))
        assert(f.save().status == 0)
        val previous = Files.readString(f.log)
        assert(f.save().status == 1)
        Files.writeString(f.rules, "invalid Turtle")
        assert(f.assess().status == 1)
        assert(Files.readString(f.log) == previous)
      }
    }
    "fail closed on unsupported schemas or a torn log without repairing it" in {
      fixture { f =>
        f.save()
        val data = Files.readString(f.log)
        for broken <- List(
            data.replace("\"schema_version\":1", "\"schema_version\":99"),
            data.dropRight(15)
          )
        do
          Files.writeString(f.log, broken)
          assert(f.history().status == 1)
          assert(f.assess().status == 1)
          assert(Files.readString(f.log) == broken)
      }
    }
  }
