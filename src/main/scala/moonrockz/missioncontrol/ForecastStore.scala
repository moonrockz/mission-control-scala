package moonrockz.missioncontrol

import java.nio.file.{Files, LinkOption, Path}
import java.util.UUID
import kyo.{<, Abort, Async, Chunk, Duration, Fiber, Result, Scope, Sync}
import moonrockz.eventing.*
import moonrockz.eventing.jsonl.*
import upickle.default.*

/** Version 1 stores the typed forecast, including the inputs used by each finding. Reading old
  * versions must never run today's planner over yesterday's data.
  */
private object ForecastCodec:
  private given ReadWriter[Id] = macroRW
  private given ReadWriter[Role] = readwriter[String].bimap(_.toString, Role.valueOf)
  private given ReadWriter[Outcome] = readwriter[String].bimap(_.toString, Outcome.valueOf)
  private given ReadWriter[Observation] = macroRW
  private given ReadWriter[Dependency] = macroRW
  private given ReadWriter[Trace.Requirement.type] = macroRW
  private given ReadWriter[Trace.PlannedCheck.type] = macroRW
  private given ReadWriter[Trace.ImplementationClaim] = macroRW
  private given ReadWriter[Trace] = macroRW
  private given ReadWriter[Subject] = macroRW
  private given ReadWriter[Scenario] = macroRW
  private given ReadWriter[Prediction] = readwriter[String].bimap(_.toString, Prediction.valueOf)
  private given ReadWriter[Check] = macroRW
  private given ReadWriter[Finding] = macroRW
  private given ReadWriter[Applicability] =
    readwriter[String].bimap(_.toString, Applicability.valueOf)
  private given ReadWriter[InputComparison] = macroRW
  private given ReadWriter[Assessment] = macroRW
  private given ReadWriter[Forecast] = macroRW
  private given ReadWriter[ClarityFinding] = macroRW
  private given ReadWriter[Scorecards] = macroRW
  private given ReadWriter[Plan] = macroRW

  def encode(plan: Plan): Chunk[Byte] = Chunk.from(writeToByteArray(plan))
  def decode(bytes: Chunk[Byte]): Plan =
    val plan = read[Plan](bytes.toArray)
    require(plan.forecasts.map(_.scenario.id).distinct.size == 2 && plan.forecasts.size == 2)
    require(plan.checks.map(_.id).distinct.size == plan.checks.size)
    plan.scorecards.foreach { cards =>
      require(cards.rubric == Scorecards.rubric, "Unsupported scorecard rubric")
      require(cards.clarity.map(_.subject) == plan.checks.map(_.id))
      require(cards.verification.map(_.subject) == plan.checks.filter(_.route).map(_.id))
    }
    plan.forecasts.foreach { forecast =>
      require(
        forecast.target.id == forecast.scenario.at && forecast.scenario.condition == plan.condition.id
      )
      require(forecast.findings.map(_.check) == plan.checks)
    }
    plan

private object ForecastStore:
  private type Failure = JsonlOpenError | EventStoreError

  private def parsed[E, A](result: Result[E, A]): A =
    result.fold(identity, e => throw IllegalArgumentException(e.toString), cause => throw cause)

  private val stream = parsed(StreamId.parse("comparison"))
  private val content = parsed(ContentType.parse("application/json"))
  private def kind(first: Boolean) =
    parsed(EventType.parse(if first then "forecast.saved" else "forecast.reassessed"))

  private def config(path: Path): JsonlConfig =
    val root = parsed(JsonlRootDir.parse(path.toString))
    require(Path.of(FsPath.fromRootDir(root).value) == path, "Unsupported history path")
    JsonlConfig
      .directory(root, EventClock.fromKyoClock, JsonlLayout.SingleLog)
      .withRecoveryPolicy(RecoveryPolicy.Strict)

  private def problem(e: Throwable): Problem =
    Problem("Forecast history unavailable. " + Option(e.getMessage).getOrElse(e.getClass.getName))

  // Keep the asynchronous store lifetime inside the synchronous CLI boundary.
  private def run[A](work: => A < (Async & Abort[Failure] & Scope)): Either[Problem, A] < Sync =
    Fiber.initUnscoped(Abort.run[Failure](Scope.run(work))).map(_.block(Duration.Infinity)).map {
      case Result.Success(Result.Success(value))                                  => Right(value)
      case Result.Success(Result.Failure(_: EventStoreError.ConcurrencyConflict)) =>
        Left(Problem("The history changed during reassessment. Reopen it and retry."))
      case Result.Success(Result.Failure(err)) =>
        Left(Problem(s"Forecast history unavailable. $err"))
      case Result.Success(Result.Panic(e)) => Left(problem(e))
      case Result.Panic(e)                 => Left(problem(e))
      case Result.Failure(err)             => Left(Problem(s"Forecast history unavailable. $err"))
    }

  private def open[FS <: JsonlFileSystem](fs: FS, config: JsonlConfig) =
    Scope.acquireRelease(JsonlStore.open(fs, config))(s => Abort.run[EventStoreError](s.close).unit)

  private def file(dir: Path, name: String): Path =
    val path = dir.resolve(name)
    require(
      Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS),
      s"Missing or unsafe history file $path"
    )
    path

  /** Snapshot both files before opening Eventing. Even its normal shared lock can create files, and
    * a reader must never repair a torn log or create a new one.
    */
  def load(directory: Path): Either[Problem, Vector[Plan]] < Sync = run {
    val dir = directory.toRealPath()
    val cfg = config(dir)
    val root = FsPath.fromRootDir(cfg.rootDir)
    def copy(fs: InMemoryFileSystem, name: String) =
      fs.injectRawFile(parsed(root.join(name)), Chunk.from(Files.readAllBytes(file(dir, name))))
    for
      fs <- InMemoryFileSystem.init
      _ <- copy(fs, "manifest.json")
      _ <- copy(fs, "events.jsonl")
      store <- open(fs, cfg)
      events <- store.eventStore.readAll()
    yield
      require(events.nonEmpty, "No saved forecast")
      val plans = events.iterator.zipWithIndex.map { (event, index) =>
        require(
          event.streamId == stream && event.streamVersion.toLong == index + 1 &&
            event.eventType == kind(index == 0) && event.schemaVersion == SchemaVersion.first,
          "Unexpected event or unsupported forecast history version"
        )
        event.data match
          case Payload.Binary(bytes, mime) if mime == content => ForecastCodec.decode(bytes)
          case _ => throw IllegalArgumentException("Unsupported forecast payload")
      }.toVector
      require(
        plans.forall(_.forecasts.map(_.scenario) == plans.head.forecasts.map(_.scenario)),
        "Scenarios changed within this history"
      )
      plans
  }

  def append(
      directory: Path,
      workspace: Path,
      previous: Int,
      plan: Plan,
      additional: Vector[Path] = Vector.empty
  ): Either[Problem, Unit] < Sync = run {
    val path = directory.toAbsolutePath
    val dir = if previous == 0 then path.getParent.toRealPath().resolve(path.getFileName)
    else path.toRealPath()
    (workspace +: additional).foreach { input =>
      val source = input.toRealPath()
      require(
        !dir.startsWith(source) && !source.startsWith(dir),
        "Choose a history directory outside the workspace"
      )
    }
    val cfg = config(dir)
    val expected = if previous == 0 then ExpectedVersion.NoStream
    else ExpectedVersion.Exact(parsed(StreamVersion.parse(previous.toLong)))
    val event = ProposedEvent(
      parsed(EventId.parse(UUID.randomUUID.toString)),
      kind(previous == 0),
      payload = Payload.Binary(ForecastCodec.encode(plan), content)
    )
    if previous == 0 then
      try Files.createDirectory(dir)
      catch
        case _: java.nio.file.FileAlreadyExistsException =>
          throw IllegalArgumentException(s"Choose a new history directory. $dir already exists.")
    else
      file(dir, "manifest.json")
      file(dir, "events.jsonl")
      file(dir, "store.lock")
    for
      fs <- OsFileSystem.init
      store <- open(fs, cfg)
      _ <- store.eventStore.append(stream, expected, Chunk(event))
    yield ()
  }
