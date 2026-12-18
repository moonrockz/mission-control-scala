package moonrockz.missioncontrol

import io.cucumber.core.cli.Main as Cucumber
import io.cucumber.scala.{EN, ScalaDsl}
import kyo.AllowUnsafe.embrace.danger
import kyo.Sync
import kyo.test.*

class JourneyTest extends Test[Any]:
  "Offline comparison" - {
    "runs the Harbor Desk and Account journeys with Cucumber-Scala" in {
      val feature = "features/impact.feature"
      assert(getClass.getClassLoader.getResource(feature) != null)
      // Cucumber also looks up its feature parser on the calling thread's loader.
      val thread = Thread.currentThread()
      val original = thread.getContextClassLoader
      val exit = try
        thread.setContextClassLoader(getClass.getClassLoader)
        Cucumber.run("--glue", "moonrockz.missioncontrol", "classpath:" + feature)
      finally thread.setContextClassLoader(original)
      assert(exit == 0)
    }
  }

class ImpactSteps extends ScalaDsl with EN:
  private var workspace = ""
  private var reports = Vector.empty[ujson.Value]

  private def query(args: String*): Unit =
    val output = Sync.Unsafe.evalOrThrow(Main.execute(args.toList :+ "--json"))
    require(output.status == 0, output.text)
    reports = ujson.read(output.text)("reports").arr.toVector

  private def ids(index: Int) = reports(index)("dependents").arr.map(_("id").str).toSet

  private val harbor = "https://moonrockz.github.io/examples/harbor-desk#"
  private def scopesFor(term: String) =
    reports.indices.filter(i => ids(i).contains(harbor + term)).toSet

  Given("the local Harbor Desk example") { () => workspace = "examples/harbor-desk" }
  Then("only the first measure affects the first reply report") { () =>
    assert(scopesFor("waitReport") == Set(0))
  }
  Then("only the second measure affects the Premium promise") { () =>
    assert(scopesFor("premiumPromise") == Set(1))
  }
  Then("both measures affect the decision to continue the pilot") { () =>
    assert(scopesFor("pilotReview") == Set(0, 1))
  }
  Then("either sender can affect first reply time") { () =>
    assert(scopesFor("firstReplyTime") == Set(0, 1))
  }
  Then("only the person can affect first human reply time and the Premium promise") { () =>
    assert(scopesFor("firstHumanReplyTime") == Set(1))
    assert(scopesFor("premiumPromise") == Set(1))
  }

  Given("the local Account example") { () => workspace = "examples/account" }
  When("I compare {string} with {string}") { (a: String, b: String) =>
    query("compare", workspace, a, b)
  }
  When("I inspect {string}") { (id: String) => query("impact", workspace, id) }
  Then("only the account-wide scope includes reading and drafting") { () =>
    val privateAccess = Set("urn:demo:read", "urn:demo:draft")
    assert(privateAccess.subsetOf(ids(0)))
    assert(ids(1).intersect(privateAccess).isEmpty)
  }
  Then("neither scope includes a banking dependency") { () =>
    assert(reports.indices.forall(i => !ids(i).contains("urn:demo:balance")))
  }
  Then("the draft review is visible in the account-wide scope") { () =>
    val draft = reports.head("dependents").arr.find(_("id").str == "urn:demo:draft").get
    assert(draft("reviewToReassess").str == "urn:demo:draft-review")
  }
  Then("one of two publishing routes has an observed passing result") { () =>
    val totals = reports.head("baselineRoutes")
    assert(totals("observed").num == 1 && totals("total").num == 2 && totals("passed").num == 1)
  }
  Then("the publishing team is responsible for the import gap") { () =>
    val job = reports.head("dependents").arr.find(_("id").str == "urn:demo:import").get
    assert(job("observation") == ujson.Null)
    assert(job("roles")("Responsible")(0).str == "urn:demo:publishing-team")
  }

  private var plan: ujson.Value = ujson.Null
  private def predictions(index: Int, ids: String*) =
    plan("forecasts")(index)("predictions").arr
      .filter(x => ids.contains(x("id").str))
      .map(_("prediction").str)
      .toList

  When("I plan verification for all accounts and for publishing only") { () =>
    val files = List("all-accounts", "publishing-only").map(id => s"$workspace/scenarios/$id.yaml")
    val output = Sync.Unsafe.evalOrThrow(Main.execute(List("plan", workspace) ++ files :+ "--json"))
    require(output.status == 0, output.text)
    plan = ujson.read(output.text)
    assert(plan("forecasts").arr.forall(_("baseline") == plan("baseline")("revision")))
  }
  Then("the account-wide forecast conflicts with reading and drafting") { () =>
    assert(predictions(0, "urn:demo:read", "urn:demo:draft") == List("Conflict", "Conflict"))
  }
  Then("publication alone preserves both access rules") { () =>
    assert(predictions(1, "urn:demo:read", "urn:demo:draft") == List("Preserved", "Preserved"))
  }
  Then("both forecasts require verification for both publishing routes") { () =>
    assert(
      (0 to 1).forall(i =>
        predictions(i, "urn:demo:editor", "urn:demo:import") == List("Required", "Required")
      )
    )
  }
  Then("the import result is still missing in the baseline") { () =>
    val job = plan("baseline")("checks").arr.find(_("id").str == "urn:demo:import").get
    assert(job("subject")("observation") == ujson.Null)
  }

  private def evidence(index: Int, subject: String) =
    plan("forecasts")(index)("assessments").arr.find(_("subject").str == s"urn:demo:$subject").get

  Then("only the publication alternative preserves the drafting review") { () =>
    assert(evidence(0, "draft")("status").str == "Reassess")
    assert(evidence(1, "draft")("status").str == "Applies")
  }
  Then("both alternatives preserve the independent text check") { () =>
    assert((0 to 1).forall(i => evidence(i, "preserveText")("status").str == "Applies"))
  }
  Then("the prior editor pass needs reassessment for each proposal") { () =>
    for i <- 0 to 1 do
      assert(evidence(i, "editor")("outcome").str == "Passed")
      assert(evidence(i, "editor")("status").str == "Reassess")
  }
