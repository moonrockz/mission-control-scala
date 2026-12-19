package moonrockz.missioncontrol

import kyo.AllowUnsafe.embrace.danger
import kyo.Sync
import kyo.test.*
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using

class RequirementMapTest extends Test[Any]:
  private def run(root: Path, id: String) =
    Sync.Unsafe.evalOrThrow(Main.execute(List("impact", root.toString, id, "--json")))

  private def report(root: Path, id: String = "product-3") =
    val result = run(root, id)
    require(result.status == 0, result.text)
    ujson.read(result.text)

  private def write(root: Path, name: String, body: String): Unit =
    val file = root.resolve(name)
    Files.createDirectories(file.getParent)
    Files.writeString(file, body.stripMargin)

  private val rows = """|| [eng-3](eng.md) | refines | [product-3](prd.md) |
                      || [eng-4](eng.md) | refines | [product-3](prd.md) |
                      || [Case 3](tests.md) | verifies | [eng-3](eng.md) |
                      || [Case 4](tests.md) | verifies | [eng-4](eng.md) |""".stripMargin

  private def map(root: Path, body: String): Unit =
    val header = """---
                   |type: Requirement map
                   |---
                   |## Relationships
                   |
                   || Source | Relation | Target |
                   || --- | --- | --- |
                   |""".stripMargin
    Files.writeString(root.resolve("kb/map.md"), header + body + "\n")

  private def workspace[A](test: Path => A): A =
    val root = Files.createTempDirectory("requirement-trace-")
    try
      write(
        root,
        ".mission-control/dictionary/links.ttl",
        """@prefix mc: <https://moonrockz.github.io/mission-control#> .
       |@prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
       |mc:refines a rdf:Property .
       |mc:verifies a rdf:Property .
       |mc:satisfies a rdf:Property .
       |"""
      )
      write(
        root,
        "kb/prd.md",
        """---
       |type: PRD
       |---
       |## Requirements
       |### Functional requirement: product-3 Explain coverage
       |"""
      )
      write(
        root,
        "kb/eng.md",
        """---
       |type: ERD
       |---
       |## Requirements
       |
       || ID | Type | Requirement |
       || --- | --- | --- |
       || eng-3 | Functional | Reassess reviews |
       || eng-4 | Non-functional | Work offline |
       |"""
      )
      write(
        root,
        "kb/tests.md",
        """---
       |type: Test Plan
       |---
       |## Cases
       |
       |3. Reassess a review
       |4. Check offline behavior
       |"""
      )
      map(root, rows)
      test(root)
    finally
      Using.resource(Files.walk(root)) { paths =>
        paths.iterator.asScala.toVector.reverse.foreach(p => Files.delete(p))
      }

  "Requirement maps" - {
    "combine independent checkouts with stable paths, baselines and scoped Markdown links" in {
      workspace { root =>
        val project = Files.createDirectory(root.resolve("project"))
        val dictionary = root.resolve(".mission-control/dictionary")
        val kb = root.resolve("kb")
        def query(options: String*) =
          Sync.Unsafe.evalOrThrow(
            Main.execute(List("impact", project.toString, "product-3") ++ options :+ "--json")
          )
        val original = report(root)
        val local = query("--kb", s"local=$kb", "--dictionary", s"local=$dictionary")
        assert(local.status == 0 && ujson.read(local.text) == original)
        val first = query("--kb", s"suite=$kb", "--dictionary", s"terms=$dictionary")
        assert(first.status == 0)
        val data = ujson.read(first.text)
        assert(data("reports")(0)("dependents")(0)("source").str == "sources/suite/kb/eng.md")
        val moved = Files.move(kb, root.resolve("shared docs"))
        val second = query("--dictionary", s"terms=$dictionary", "--kb", s"suite=$moved")
        assert(second == first)
        Files.writeString(
          moved.resolve("prd.md"),
          "\nChange",
          java.nio.file.StandardOpenOption.APPEND
        )
        val edited = query("--dictionary", s"terms=$dictionary", "--kb", s"suite=$moved")
        assert(ujson.read(edited.text)("baseline") != data("baseline"))
        assert(query("--kb", s"suite=$moved").text.contains("Undeclared dictionary property"))
      }
    }
    "isolate identical document names and prevent a map from borrowing missing endpoints" in {
      workspace { root =>
        val other = Files.createDirectory(root.resolve("other"))
        Using.resource(Files.list(root.resolve("kb"))) { files =>
          files.iterator.asScala.foreach(file => Files.copy(file, other.resolve(file.getFileName)))
        }
        def query = Sync.Unsafe.evalOrThrow(
          Main.execute(
            List("impact", root.toString, "product-3", "--kb", s"other=$other", "--json")
          )
        )
        val result = query
        assert(result.status == 2)
        val ids = ujson.read(result.text)("candidates").arr.map(_("id").str)
        assert(ids.size == 2 && ids.exists(_.contains("/sources/other/kb/")))
        Files.delete(other.resolve("prd.md"))
        assert(query.text.contains("Missing local document"))
        Files.writeString(
          other.resolve("map.md"),
          Files.readString(other.resolve("map.md")).replace("(prd.md)", "(../../../kb/prd.md)")
        )
        assert(query.text.contains("Outside sources/other/kb/"))
      }
    }
    "trace typed links through the shared dataset without inventing observations" in {
      workspace { root =>
        val before = Files.readString(root.resolve("kb/map.md"))
        val result = report(root)("reports")(0)
        val effects = result("dependents").arr.toList
        assert(effects.map(_("label").str) == List("eng-3", "eng-4", "Case 3", "Case 4"))
        assert(
          effects.last("path").arr.map(_("source").str).toList == List("kb/map.md", "kb/map.md")
        )
        assert(
          effects.last("path").arr.map(_("predicate").str.split("#").last).toList == List(
            "refines",
            "verifies"
          )
        )
        assert(effects.takeRight(2).forall(_("trace")("kind").str == "plannedCheck"))
        assert(effects.forall(_("observation") == ujson.Null))
        assert(Files.readString(root.resolve("kb/map.md")) == before)
      }
    }
    "only mapped Markdown and the RDF inputs change the baseline" in {
      workspace { root =>
        val before = report(root)
        write(root, "kb/note.md", "## Relationships\nMention product-3")
        assert(report(root) == before)
        Files.writeString(
          root.resolve("kb/eng.md"),
          "\nA local edit",
          java.nio.file.StandardOpenOption.APPEND
        )
        val after = report(root)
        assert(after("baseline") != before("baseline"))
        map(root, rows.linesIterator.toList.reverse.mkString("\n"))
        assert(report(root)("reports") == after("reports"))
        assert(report(root)("baseline") != after("baseline"))
      }
    }
    "a revision-bound claim remains distinct from a check result" in {
      workspace { root =>
        map(root, rows + "\n| [Owner rule](evidence.md) | satisfies | [eng-3](eng.md) |")
        val evidence =
          "---\ntype: Implementation evidence\nevidence_ref: urn:log\nlimits: Local only\n"
        write(root, "kb/evidence.md", evidence + "---\n")
        assert(run(root, "product-3").text.contains("missing revision"))
        write(root, "kb/evidence.md", evidence + "revision: abc123\n---\n")
        val claim =
          report(root)("reports")(0)("dependents").arr.find(_("label").str == "Owner rule").get
        assert(claim("trace")("kind").str == "implementationClaim")
        assert(claim("trace")("revision").str == "abc123")
        assert(claim("trace")("limits").str == "Local only")
        assert(claim("observation") == ujson.Null)
      }
    }
    "reject missing, external, misclassified and undeclared endpoints" in {
      workspace { root =>
        val invalid = List("missing.md", "https://example.invalid/plan.md", "../tests.md", "eng.md")
        invalid.foreach { link =>
          map(root, rows.replace("tests.md", link))
          assert(run(root, "product-3").status == 1)
        }
        map(root, rows.replace("eng-3", "eng-33"))
        assert(run(root, "product-3").text.contains("undeclared requirement eng-33"))
        map(root, rows.replace("Case 3", "Case 5"))
        assert(run(root, "product-3").text.contains("missing Case 5"))
        map(root, rows.replace("refines", "invents"))
        assert(run(root, "product-3").text.contains("Undeclared dictionary property"))
      }
    }
    "respect a dictionary subproperty and preserve its exact predicate" in {
      workspace { root =>
        write(
          root,
          ".mission-control/dictionary/custom.ttl",
          """@prefix mc: <https://moonrockz.github.io/mission-control#> .
         |mc:checks a <http://www.w3.org/1999/02/22-rdf-syntax-ns#Property> ;
         | <http://www.w3.org/2000/01/rdf-schema#subPropertyOf> mc:verifies .
         |"""
        )
        map(root, rows.replace("verifies", "checks"))
        val check = report(root)("reports")(0)("dependents").arr.last
        assert(check("trace")("kind").str == "plannedCheck")
        assert(check("path").arr.last("predicate").str.endsWith("#checks"))
      }
    }
    "dedicated requirements resolve by ID and duplicate labels need an IRI" in {
      workspace { root =>
        write(root, "kb/other.md", "---\ntype: Requirement\nid: product-3\n---\n")
        map(root, rows + "\n| [eng-4](eng.md) | refines | [product-3](other.md) |")
        val ambiguous = run(root, "product-3")
        assert(ambiguous.status == 2)
        val ids = ujson.read(ambiguous.text)("candidates").arr.map(_("id").str)
        assert(ids.distinct.size == 2)
        assert(report(root, ids.head)("reports")(0)("dependents").arr.size == 2)
      }
    }
  }
