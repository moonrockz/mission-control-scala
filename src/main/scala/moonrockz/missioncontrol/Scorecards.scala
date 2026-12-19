package moonrockz.missioncontrol

/** The local rubric checks declared links to a defined scope. It cannot judge the prose. */
private final case class ClarityFinding(subject: Id, gap: Option[String])

private final case class Scorecards(
    rubric: Id,
    clarity: Vector[ClarityFinding],
    verification: Vector[Assessment]
):
  val resolved = clarity.count(_.gap.isEmpty)
  val observed = verification.count(_.outcome.isDefined)
  val passed = verification.count(_.outcome.contains(Outcome.Passed))
  val applicable = verification.count(_.status == Applicability.Applies)
  val issues = Vector(
    Option.when(resolved < clarity.size)("Unresolved meaning"),
    Option.when(verification.isEmpty)("No routes in scope"),
    Option.when(observed < verification.size)("Missing results"),
    Option.when(passed < observed)("Failed checks"),
    Option.when(verification.exists(a => a.outcome.isDefined && a.status != Applicability.Applies))(
      "Result applicability unconfirmed"
    )
  ).flatten

private object Scorecards:
  val rubric = Id("https://moonrockz.github.io/mission-control/rubrics/requirement-impact/0.1.0")

  def assess(
      scope: Subject,
      checks: Vector[Check],
      pathGap: Id => Option[String],
      baseline: Vector[Assessment]
  ): Scorecards =
    val undefined = Option
      .when(scope.definition.forall(_.trim.isEmpty))(s"Missing definition for ${scope.id.iri}")
    val clarity = checks.map(c => ClarityFinding(c.id, undefined.orElse(pathGap(c.id))))
    val bySubject = baseline.map(a => a.subject -> a).toMap
    val routes = checks.filter(_.route).map { c =>
      val assessment = bySubject(c.id)
      c.gap match
        case Some(reason) if assessment.outcome.isDefined =>
          assessment.copy(status = Applicability.Unknown, reasons = Vector(reason))
        case _ => assessment
    }
    Scorecards(rubric, clarity, routes)

/** A confirmed occurrence shares one finding ID across scorecards for the same revision. A
  * suggested match leaves the IDs distinct. Retain every contribution for inspection.
  */
final case class Deduction(finding: Id, scorecard: Id, points: BigDecimal, weight: BigDecimal):
  require(points >= 0 && points <= 100 && weight >= 0 && weight <= 1)
  val weighted: BigDecimal = points * weight

object Deduction:
  def counted(contributions: Vector[Deduction]): Vector[Deduction] =
    contributions.groupBy(_.finding).toVector.sortBy(_._1.iri).map { (_, group) =>
      group.minBy(d => (-d.weighted, d.scorecard.iri, d.points, d.weight))
    }
