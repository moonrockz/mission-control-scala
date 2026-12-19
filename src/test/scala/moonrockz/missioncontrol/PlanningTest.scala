package moonrockz.missioncontrol

import kyo.AllowUnsafe.embrace.danger
import kyo.Sync
import kyo.test.*
import java.nio.file.{Files, Path}
import scala.util.Using
import scala.jdk.CollectionConverters.*

class PlanningTest extends Test[Any]:
  private val example = Path.of("examples/account")
  private val rules = ".mission-control/impact/publishing.ttl"
  private val planning = ".mission-control/impact/planning.ttl"
  private val left = "scenarios/all-accounts.yaml"
  private val right = "scenarios/publishing-only.yaml"

  private def copy[A](test: Path => A): A =
    val root = Files.createTempDirectory("planning-")
    try
      Using.resource(Files.walk(example)) { paths =>
        paths.iterator.asScala.foreach { file =>
          val dest = root.resolve(example.relativize(file))
          if Files.isDirectory(file) then Files.createDirectories(dest) else Files.copy(file, dest)
        }
      }
      test(root)
    finally
      Using.resource(Files.walk(root)) { paths =>
        paths.iterator.asScala.toVector.reverse.foreach(p => Files.delete(p))
      }

  private def edit(root: Path, path: String)(change: String => String): Unit =
    val file = root.resolve(path)
    Files.writeString(file, change(Files.readString(file)))

  private def run(root: Path, first: String = left, second: String = right) =
    Sync.Unsafe.evalOrThrow(
      Main.execute(
        List(
          "plan",
          root.toString,
          root.resolve(first).toString,
          root.resolve(second).toString,
          "--json"
        )
      )
    )

  private def result(root: Path, first: String = left, second: String = right) =
    val output = run(root, first, second)
    require(output.status == 0, output.text)
    ujson.read(output.text)

  private def finding(plan: ujson.Value, index: Int, id: String) =
    plan("forecasts")(index)("predictions").arr.find(_("id").str == s"urn:demo:$id").get

  private val evidence = ".mission-control/impact/evidence.ttl"
  private def assessed(plan: ujson.Value, index: Int, subject: String) =
    plan("forecasts")(index)("assessments").arr.find(_("subject").str == s"urn:demo:$subject").get

  "Baseline scorecards" - {
    "show the missing route even when all four checks have a path to the definition" in {
      val plan = result(example)
      val cards = plan("baseline")("scorecards")
      val clarity = cards("domainClarity")
      assert(clarity("total").num == 4 && clarity("resolved").num == 4)
      val verification = cards("verification")
      assert(verification("observed").num == 1 && verification("total").num == 2)
      assert(verification("passed").num == 1 && verification("applicable").num == 1)
      assert(cards("issues").arr.map(_.str).toList == List("Missing results"))
      assert(verification("findings")(0)("reference").str == "urn:demo:editor-check")
      assert(verification("findings")(1)("status").str == "Missing")
      assert(
        clarity("findings").arr.map(_("subject").str).toList ==
          plan("baseline")("checks").arr.map(_("id").str).toList
      )
    }
    "removing and restoring the editor result changes verification coverage alone" in {
      copy { root =>
        val original = Files.readString(root.resolve(rules))
        val before = result(root)("baseline")("scorecards")
        edit(root, rules)(
          _.replace(
            "mc:outcome \"passed\" ; mc:revision \"sample-1\" ; mc:evidence demo:editor-check .",
            "."
          )
        )
        val after = result(root)("baseline")("scorecards")
        assert(after("verification")("observed").num == 0)
        assert(after("verification")("passed").num == 0)
        assert(after("domainClarity") == before("domainClarity"))
        Files.writeString(root.resolve(rules), original)
        assert(result(root)("baseline")("scorecards") == before)
      }
    }
    "explain an unresolved meaning and distinguish a stale pass from applicable evidence" in {
      copy { root =>
        edit(root, rules)(_ + "\ndemo:read mc:unresolvedTerm \"Account\" .\n")
        val partial = result(root)("baseline")("scorecards")
        assert(partial("domainClarity")("resolved").num == 3)
        assert(
          partial("domainClarity")("findings").render().contains("Missing concept link: Account")
        )
        edit(root, rules)(_.replace("rdfs:comment", "demo:otherText"))
        val changed = result(root)("baseline")("scorecards")
        assert(changed("domainClarity")("resolved").num == 0)
        assert(changed("verification")("passed").num == 1)
        assert(changed("verification")("applicable").num == 0)
        assert(changed("issues").render().contains("applicability unconfirmed"))
      }
    }
    "a shared finding deducts the largest weighted amount once, regardless of order" in {
      val shared = Id("urn:demo:link-1")
      val penalties = Vector(
        Deduction(shared, Id("urn:demo:integrity"), 10, BigDecimal("0.50")),
        Deduction(shared, Id("urn:demo:clarity"), 5, BigDecimal("0.30")),
        Deduction(shared, Id("urn:demo:trace"), 15, BigDecimal("0.20"))
      )
      penalties.permutations.foreach { reports =>
        val counted = Deduction.counted(reports)
        assert(counted == Vector(penalties.head))
        assert(BigDecimal(100) - counted.map(_.weighted).sum == 95)
      }
      // Similar wording is only a suggestion. Without a shared ID, each occurrence counts.
      val separate = penalties.zipWithIndex.map((p, i) => p.copy(finding = Id(s"urn:demo:link-$i")))
      assert(
        BigDecimal(100) - Deduction.counted(separate).map(_.weighted).sum == BigDecimal("90.5")
      )
      val tie = penalties(1).copy(points = 10, weight = BigDecimal("0.50"))
      assert(
        Deduction.counted(Vector(tie, penalties.head)) == Deduction.counted(
          Vector(penalties.head, tie)
        )
      )
    }
  }

  "Evidence applicability" - {
    "is claim-specific and keeps the original outcome separate from applicability" in {
      val plan = result(example)
      val review = assessed(plan, 1, "draft")
      assert(review("status").str == "Applies")
      assert(review("reference").str == "urn:demo:draft-review")
      assert(review("inputs").arr.forall(i => i("recorded") == i("current")))
      assert(assessed(plan, 0, "draft")("status").str == "Reassess")
      for i <- 0 to 1 do
        assert(assessed(plan, i, "editor")("status").str == "Reassess")
        assert(assessed(plan, i, "editor")("outcome").str == "Passed")
        assert(assessed(plan, i, "import")("status").str == "Missing")
        assert(assessed(plan, i, "preserveText")("status").str == "Applies")
    }
    "a new definition at the same IRI invalidates the review but leaves the text result alone" in {
      copy { root =>
        edit(root, rules)(_.replace("The record of one user", "A different definition"))
        val plan = result(root)
        val review = assessed(plan, 1, "draft")
        assert(review("status").str == "Reassess")
        assert(
          review("reasons").arr.map(_.str).toList == List("Input changed: urn:mc:vocab#Account")
        )
        assert(assessed(plan, 1, "preserveText")("status").str == "Applies")
      }
    }
    "changes to publication, an unrelated account and file formatting leave drafting evidence intact" in {
      copy { root =>
        edit(root, rules)(
          _.replace("label \"Publish\"", "label \"New publication rule\"") + "\n# description\n"
        )
        edit(root, ".mission-control/dictionary/terms.ttl")(
          _.replace("A financial account", "A different bank account")
        )
        val plan = result(root)
        assert(assessed(plan, 1, "draft") == assessed(result(example), 1, "draft"))
        assert(
          assessed(plan, 1, "editor")("reasons")
            .render()
            .contains("Input changed: urn:demo:publish")
        )
      }
    }
    "unavailable records, unknown producers and absent policies cannot establish applicability" in {
      copy { root =>
        val baseline = Files.readString(root.resolve(evidence))
        for (remove, reason) <- List(
            "mc:producer demo:reviewer ;" -> "Missing producer",
            "demo:draft mc:acceptsProducer demo:reviewer ." -> "No producer policy",
            "mc:subject <urn:mc:vocab#Account> ;" -> "Missing input subject",
            "demo:account-input, " -> "No recorded input",
            "mc:forSubject demo:draft ;" -> "Missing original subject"
          )
        do
          Files.writeString(root.resolve(evidence), baseline.replace(remove, ""))
          val plan = result(root)
          val review = assessed(plan, 1, "draft")
          assert(review("status").str == "Unknown")
          assert(review("reasons").render().contains(reason))
          assert(assessed(plan, 1, "preserveText")("status").str == "Applies")
        Files.delete(root.resolve(evidence))
        assert(assessed(result(root), 1, "draft")("status").str == "Unknown")
      }
    }
    "the wrong subject and an additional prerequisite both block a matching review" in {
      copy { root =>
        edit(root, evidence)(_.replace("forSubject demo:draft", "forSubject demo:read"))
        val review = assessed(result(root), 1, "draft")
        assert(review("status").str == "Reassess")
        assert(review("reasons").render().contains("Result concerns urn:demo:read"))
        edit(root, rules)(_ + "\ndemo:draft mc:depends-on demo:read .\n")
        val changed = assessed(result(root), 1, "draft")
        assert(changed("status").str == "Unknown")
        assert(changed("reasons").render().contains("No recorded input for urn:demo:read"))
      }
    }
    "an observation on a new revision without supporting details stays visible and unqualified" in {
      copy { root =>
        edit(root, rules)(
          _ + "\ndemo:import mc:outcome \"failed\" ; mc:revision \"later\" ; mc:evidence demo:failure .\n"
        )
        val item = assessed(result(root), 1, "import")
        assert(item("status").str == "Unknown")
        assert(item("outcome").str == "Failed")
        assert(item("revision").str == "later")
      }
    }
  }

  "Planning scenarios" - {
    "reversing alternatives preserves their identities and conclusions" in {
      val a = result(example)
      val b = result(example, right, left)
      assert(a("baseline") == b("baseline"))
      assert(a("forecasts").arr.toList == b("forecasts").arr.reverse.toList)
      assert(a("forecasts")(0)("revision") != a("forecasts")(1)("revision"))
      assert(!a.render().contains("urn:bank:Account"))
      assert(finding(a, 0, "draft")("reviewImpact").str == "Reassess")
      assert(finding(a, 1, "draft")("reviewImpact").str == "No change in scope")
      assert(
        finding(a, 0, "import")("path").arr.map(_("subject").str).toList == List(
          "urn:demo:publish",
          "urn:demo:import"
        )
      )
      assert(a("forecasts").arr.forall(_("buildCost") == ujson.Null))
    }
    "editing an alternative changes only its forecast and revision" in {
      copy { root =>
        val a = result(root)
        edit(root, left)(_.replace("urn:mc:vocab#Account", "urn:demo:publish"))
        val b = result(root)
        assert(a("baseline") == b("baseline"))
        assert(a("forecasts")(1) == b("forecasts")(1))
        assert(a("forecasts")(0)("revision") != b("forecasts")(0)("revision"))
        assert(finding(b, 0, "draft")("prediction").str == "Preserved")
        assert(finding(b, 0, "editor")("prediction").str == "Required")
        edit(root, left)(_.replace("immediately", "after migration"))
        val c = result(root)
        assert(b("forecasts")(0)("revision") != c("forecasts")(0)("revision"))
        assert(b("forecasts")(1) == c("forecasts")(1))
      }
    }
    "a scenario edit during workspace capture requests a retry" in {
      copy { root =>
        val comparison = ScenarioReader.compare(root.resolve(left), root.resolve(right)) {
          edit(root, left)(_.replace("immediately", "after migration"))
          WorkspaceReader.read(root)
        }
        val result = Sync.Unsafe.evalOrThrow(comparison)
        assert(result.left.exists(_.message.contains("Retry the comparison")))
      }
    }
    "local edits appear in both forecasts without publishing or changing the workspace" in {
      copy { root =>
        val a = result(root)
        edit(root, rules)(_.replace("The record of one user", "Locally edited definition"))
        val source = Files.readString(root.resolve(rules))
        val b = result(root)
        val revision = b("baseline")("revision")
        assert(a("baseline")("revision") != revision)
        assert(b("baseline")("scope")("definition").str.startsWith("Locally edited definition"))
        assert(b("forecasts").arr.forall(_("baseline") == revision))
        assert(a("forecasts")(0)("revision") == b("forecasts")(0)("revision"))
        assert(Files.readString(root.resolve(rules)) == source)
      }
    }
    "existing access requirements stay unchanged unless the baseline contradicts itself" in {
      copy { root =>
        val permission = "demo:draft mc:allowsWithout demo:verifiedIdentity"
        val restriction = "demo:draft mc:requires demo:verifiedIdentity"
        edit(root, planning)(_.replace(permission, restriction))
        val required = result(root)
        assert(finding(required, 0, "draft")("prediction").str == "Unchanged")
        assert(finding(required, 1, "draft")("prediction").str == "Unchanged")
        edit(root, planning)(_ + s"\n$permission .\n")
        val contradictory = result(root)
        assert(finding(contradictory, 0, "draft")("prediction").str == "Unknown")
        assert(finding(contradictory, 1, "draft")("prediction").str == "Unknown")
      }
    }
    "missing permissions and missing dependencies remain unknown for the affected user" in {
      copy { root =>
        edit(root, planning)(
          _.replace("demo:read mc:allowsWithout demo:verifiedIdentity ;", "demo:read")
        )
        val a = result(root)
        assert(finding(a, 0, "read")("prediction").str == "Unknown")
        assert(finding(a, 1, "read")("prediction").str == "Unknown")
        assert(a.render().contains("Missing access rule for urn:demo:read"))
        assert(finding(a, 0, "draft")("prediction").str == "Conflict")
        edit(root, rules)(
          _.replace(
            "demo:read rdfs:label \"Read private posts\" ;\n    demo:usesConcept <urn:mc:vocab#Account> ;",
            "demo:read"
          )
        )
        val b = result(root)
        assert(b.render().contains("Missing dependency path"))
        assert(finding(b, 1, "draft")("prediction").str == "Preserved")
      }
    }
    "an unresolved concept leaves other paths intact" in {
      copy { root =>
        edit(root, rules)(_ + "\ndemo:read mc:unresolvedTerm \"Account\" .\n")
        val plan = result(root)
        assert(finding(plan, 0, "read")("prediction").str == "Unknown")
        assert(
          plan("baseline")("checks").arr
            .find(_("id").str == "urn:demo:read")
            .get("gap")
            .str
            .contains("Missing concept link: Account")
        )
        assert(finding(plan, 0, "draft")("prediction").str == "Conflict")
      }
    }
    "a narrower condition at one publishing route leaves the other route unchanged" in {
      copy { root =>
        edit(root, right)(_.replace("urn:demo:publish", "urn:demo:editor"))
        val plan = result(root)
        assert(finding(plan, 1, "editor")("prediction").str == "Required")
        assert(finding(plan, 1, "import")("prediction").str == "Unchanged")
        assert(finding(plan, 0, "import")("prediction").str == "Required")
      }
    }
    "an unresolved alternative path does not inherit a clean shortcut" in {
      copy { root =>
        edit(root, rules)(
          _ + "\ndemo:editor demo:usesConcept <urn:mc:vocab#Account> .\ndemo:publish mc:unresolvedTerm \"publisher\" .\n"
        )
        val plan = result(root)
        assert(finding(plan, 0, "editor")("prediction").str == "Required")
        assert(finding(plan, 1, "editor")("prediction").str == "Unknown")
        assert(finding(plan, 1, "editor")("gap").str.contains("publisher"))
        assert(finding(plan, 1, "read")("prediction").str == "Preserved")
      }
    }
    "coverage links never carry conditions and cycles terminate" in {
      copy { root =>
        edit(root, rules)(
          _ + "\ndemo:publish mc:depends-on demo:editor .\ndemo:read mc:verifies demo:publish .\n"
        )
        val plan = result(root)
        assert(finding(plan, 1, "read")("prediction").str == "Preserved")
        assert(plan("forecasts")(1)("predictions").arr.length == 4)
      }
    }
    "an existing requirement stays visible and cannot be proposed again" in {
      copy { root =>
        edit(root, rules)(_ + "\ndemo:editor mc:requires demo:verifiedIdentity .\n")
        val plan = result(root)
        assert(finding(plan, 1, "editor")("prediction").str == "Unchanged")
        edit(root, right)(_.replace("urn:demo:publish", "urn:demo:editor"))
        assert(run(root).text.contains("already requires"))
      }
    }
    "reject duplicate IDs, ambiguous labels, unrelated targets and unknown edits" in {
      copy { root =>
        assert(run(root, left, left).text.contains("distinct scenario IDs"))
        val yaml = Files.readString(root.resolve(left))
        List(
          yaml.replace("urn:mc:vocab#Account", "Account"),
          yaml.replace("urn:mc:vocab#Account", "urn:bank:Account"),
          yaml + "apply: true\n",
          yaml + "at: urn:demo:publish\n",
          yaml.replaceAll("(?m)^  - .*\n", "").replace("assumptions:", "assumptions: []")
        ).foreach { bad =>
          Files.writeString(root.resolve(left), bad)
          assert(run(root).status == 1)
        }
      }
    }
  }
