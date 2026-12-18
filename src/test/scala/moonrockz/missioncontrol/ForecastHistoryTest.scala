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
        assert(failed("coverage") == ujson.Obj("routes" -> 2, "observed" -> 2, "passed" -> 1))
        assert(failed("changes").render().contains("Failed at sample-2"))
        f.supply("passed", "retry")
        val passed = f.version(f.assess())
        assert(passed("coverage") == ujson.Obj("routes" -> 2, "observed" -> 2, "passed" -> 2))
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
