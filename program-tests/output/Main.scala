def step(): Unit =
  move()
  println("moved")

@main def main(): Unit =
  println("Starting")
  step()
  print("a\t"); System.out.println("b\\c")
  printf("%d moves\n", 3)
  List(1).foreach(_ => Console.out.println("from a lambda"))
  System.err.print("to stderr")
