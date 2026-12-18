package moonrockz.missioncontrol

import kyo.AllowUnsafe.embrace.danger
import kyo.Sync
import kyo.test.*
import java.nio.file.{Files, Path}
import scala.util.Using
import scala.jdk.CollectionConverters.*

class ImpactTest extends Test[Any]:
  private def run(args: String*) = Sync.Unsafe.evalOrThrow(Main.execute(args.toList))

  private def workspace[A](turtle: String)(test: Path => A): A =
    val dir = Files.createTempDirectory("impact-test-")
    try
      val data = Files.createDirectories(dir.resolve(".mission-control/impact"))
      Files.writeString(
        data.resolve("test.ttl"),
        """@prefix mc: <https://moonrockz.github.io/mission-control#> .
        |@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
        |@prefix x: <urn:test:> .
        |""".stripMargin + turtle
      )
      test(dir)
    finally
      Using.resource(Files.walk(dir)) { paths =>
        paths.iterator.asScala.toVector.reverse.foreach(p => Files.delete(p))
      }

  "Impact analysis" - {
    "read named dictionaries alone and resolve shared IRIs across files" in {
      workspace("x:b mc:depends-on x:a .") { root =>
        val shared = Files.createDirectory(root.resolve("shared"))
        val more = Files.createDirectory(root.resolve("more"))
        val label = "<http://www.w3.org/2004/02/skos/core#prefLabel>"
        Files.writeString(shared.resolve("terms.ttl"), s"""<urn:test:a> $label "Alpha"@en .""")
        Files.writeString(more.resolve("terms.ttl"), s"""<urn:test:a> $label "Alfa"@es .""")
        def query = run(
          "impact",
          root.toString,
          "urn:test:a",
          "--dictionary",
          s"team=$shared",
          "--dictionary",
          s"suite=$more",
          "--json"
        )
        val report = ujson.read(query.text)("reports")(0)
        assert(report("dependents")(0)("id").str == "urn:test:b")
        Files.writeString(more.resolve("terms.ttl"), s"""<urn:test:a> $label "Other"@en .""")
        val conflict = query
        assert(
          conflict.status == 1 && conflict.text.contains("sources/team/") && conflict.text.contains(
            "sources/suite/"
          )
        )
      }
    }
    "reject duplicate, invalid, missing, empty, overlapping and linked folders" in {
      workspace("x:a rdfs:label \"A\" .") { root =>
        def query(options: String*) = run((List("impact", root.toString, "A") ++ options)*)
        val dict = Files.createDirectory(root.resolve("shared"))
        assert(query("--dictionary", s"a=$dict", "--dictionary", s"a=$dict").status == 2)
        assert(query("--kb", s"../a=$dict").status == 2)
        assert(query("--kb").status == 2)
        assert(query("--dictionary", s"a=$dict/missing").status == 1)
        assert(query("--dictionary", s"a=$dict").status == 1)
        Files.writeString(dict.resolve("terms.ttl"), "<urn:test:c> <urn:test:p> <urn:test:d> .")
        assert(query("--dictionary", s"a=$dict", "--dictionary", s"b=$dict").status == 1)
        val link = Files.createSymbolicLink(root.resolve("link"), dict)
        assert(query("--dictionary", s"a=$link").status == 1)
        Files.createSymbolicLink(dict.resolve("linked.ttl"), dict.resolve("terms.ttl"))
        assert(query("--dictionary", s"a=$dict").text.contains("symbolic link"))
      }
    }
    "publishes the Moonrockz schema and dependency IRIs in the offline report" in {
      val result = ujson.read(run("impact", "examples/account", "urn:demo:publish", "--json").text)
      assert(result("schema").str == "https://moonrockz.github.io/schemas/mission-control/impact/1")
      val paths = result("reports")(0)("dependents").arr.map(_("path")(0)("predicate").str)
      assert(paths.toList == List.fill(2)("https://moonrockz.github.io/mission-control#depends-on"))
    }

    "labels are ambiguous, IRIs are authoritative" in {
      val result = run("impact", "examples/account", "Account", "--json")
      assert(result.status == 2)
      val ids = ujson.read(result.text)("candidates").arr.map(_("id").str).toList
      assert(ids == List("urn:bank:Account", "urn:mc:vocab#Account"))
      val bank = run("impact", "examples/account", "urn:bank:Account")
      assert(bank.text.contains("Show balance"))
      assert(!bank.text.contains("Publish"))
    }

    "a cycle and a diamond yield one shortest path and no self-impact" in {
      workspace("""x:a rdfs:label "A"; mc:depends-on x:d .
                   x:b mc:depends-on x:a .
                   x:c mc:depends-on x:a .
                   x:d mc:depends-on x:c, x:b .""") { dir =>
        val data = ujson.read(run("impact", dir.toString, "A", "--json").text)
        val results = data("reports")(0)("dependents").arr
        assert(results.map(_("id").str).toList == List("urn:test:b", "urn:test:c", "urn:test:d"))
        assert(results.last("path")(0)("subject").str == "urn:test:b")
      }
    }

    "a disconnected reference remains unknown and the valid path survives" in {
      workspace("""x:a rdfs:label "A" .
                   x:b mc:depends-on x:a .
                   x:c mc:depends-on x:missing .
                   x:d mc:unresolvedTerm "Account" .""") { dir =>
        val result = ujson.read(run("impact", dir.toString, "A", "--json").text)
        assert(result("workspaceGaps").arr.length == 2)
        assert(result("reports")(0)("dependents").arr.size == 1)
      }
    }

    "a failed route counts as observed while a planned route does not" in {
      workspace("""x:a rdfs:label "A" .
                   x:b a mc:PublishingRoute; mc:depends-on x:a; mc:outcome "failed";
                     mc:revision "v1"; mc:evidence x:log .
                   x:c a mc:PublishingRoute; mc:depends-on x:a .""") { dir =>
        val result = ujson.read(run("impact", dir.toString, "A", "--json").text)
        val counts = result("reports")(0)("baselineRoutes")
        assert(counts("total").num == 2)
        assert(counts("observed").num == 1)
        assert(counts("passed").num == 0)
      }
    }

    "reject an outcome without provenance" in {
      workspace("""x:a a mc:PublishingRoute; mc:outcome "passed" .""") { dir =>
        val result = run("impact", dir.toString, "urn:test:a")
        assert(result.status == 1)
        assert(result.text.contains("revision and evidence"))
      }
    }

    "the same inputs give identical JSON and an uncommitted change changes the baseline" in {
      workspace("""x:a rdfs:label "A" .""") { dir =>
        def report = run("impact", dir.toString, "A", "--json").text
        val before = report
        assert(before == report)
        Files.writeString(
          dir.resolve(".mission-control/impact/test.ttl"),
          "\nx:b mc:depends-on x:a .",
          java.nio.file.StandardOpenOption.APPEND
        )
        assert(ujson.read(before)("baseline").str != ujson.read(report)("baseline").str)
      }
    }

    "invalid Turtle names the file and fails closed" in {
      workspace("x:a rdfs:label") { dir =>
        val result = run("impact", dir.toString, "urn:test:a")
        assert(result.status == 1)
        assert(result.text.contains("test.ttl"))
      }
    }

    "nested dictionary schemes and transitive property extensions retain source paths" in {
      workspace("""x:a rdfs:label "A" . x:b x:uses x:a .""") { dir =>
        val folder = Files.createDirectories(dir.resolve(".mission-control/dictionary/frameworks"))
        Files.writeString(
          folder.resolve("properties.ttl"),
          """
          @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
          <urn:test:uses> rdfs:subPropertyOf <urn:test:relies> .
          <urn:test:relies> rdfs:subPropertyOf <https://moonrockz.github.io/mission-control#depends-on> .
          <urn:test:c> <https://moonrockz.github.io/mission-control#unresolvedTerm> "Account" .
        """
        )
        val result = ujson.read(run("impact", dir.toString, "A", "--json").text)
        assert(result("reports")(0)("dependents")(0)("id").str == "urn:test:b")
        assert(
          result("workspaceGaps")(0)(
            "source"
          ).str == ".mission-control/dictionary/frameworks/properties.ttl"
        )
      }
    }

    "reversing a comparison swaps its scopes without changing the baseline" in {
      def compare(a: String, b: String) =
        ujson.read(run("compare", "examples/account", a, b, "--json").text)
      val forward = compare("urn:mc:vocab#Account", "urn:demo:publish")
      val reverse = compare("urn:demo:publish", "urn:mc:vocab#Account")
      assert(forward("baseline") == reverse("baseline"))
      assert(forward("reports")(0) == reverse("reports")(1))
      assert(forward("difference")("onlyFirst") == reverse("difference")("onlySecond"))
    }

    "empty and invalid requests fail" in {
      assert(run().status == 2)
      assert(run("impact", "examples/account", "unknown").status == 2)
      assert(run("impact", "missing-workspace", "Account").status == 1)
      assert(run("unknown-command").status == 2)
      assert(run("impact", "--unknown-flag", "examples/account", "Account").status == 2)
    }

    "case-app supports flexible option order and command help" in {
      val topHelp = run("--help")
      assert(topHelp.status == 0 && topHelp.text.contains("impact") && topHelp.text.contains("gap"))
      val cmdHelp = run("impact", "--help")
      assert(
        cmdHelp.status == 0 &&
          cmdHelp.text.contains("--dictionary") &&
          cmdHelp.text.contains("--kb") &&
          cmdHelp.text.contains("--json")
      )
      val reordered = run("--json", "examples/harbor-desk", "First human reply time")
      assert(reordered.status == 2)
      val flagsFirst = run("impact", "--json", "examples/harbor-desk", "First human reply time")
      assert(flagsFirst.status == 0)
      assert(
        ujson.read(flagsFirst.text)("reports")(0)("root")("label").str == "First human reply time"
      )
      workspace("x:b mc:depends-on x:a .") { root =>
        val dict = Files.createDirectory(root.resolve("shared"))
        Files.writeString(
          dict.resolve("terms.ttl"),
          """<urn:test:a> <http://www.w3.org/2004/02/skos/core#prefLabel> "Alpha"@en ."""
        )
        val mixed = run(
          "impact",
          "--json",
          "--dictionary",
          s"team=$dict",
          root.toString,
          "Alpha"
        )
        assert(mixed.status == 0)
        assert(ujson.read(mixed.text)("reports")(0)("dependents")(0)("id").str == "urn:test:b")
      }
    }
  }
