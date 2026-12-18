package moonrockz.missioncontrol

import io.cucumber.core.cli.Main as Cucumber
import io.cucumber.scala.{EN, ScalaDsl}
import kyo.AllowUnsafe.embrace.danger
import kyo.Sync
import kyo.test.*

class JourneyTest extends Test[Any]:
  "Offline comparison" - {
    "runs the Account journeys with Cucumber-Scala" in {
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
