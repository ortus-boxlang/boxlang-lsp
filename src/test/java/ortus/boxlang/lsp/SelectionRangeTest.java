package ortus.boxlang.lsp;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.SelectionRange;
import org.eclipse.lsp4j.SelectionRangeParams;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class SelectionRangeTest extends BaseTest {

	private static final Path	HOVER_CLASS		= Paths.get( "src/test/resources/files/hoverTestClass.bx" );
	private static final Path	SELECTION_BX	= Paths.get( "src/test/resources/test-bx-project/src/selectionRangeTest/selectionRange.bx" );
	private static final Path	SELECTION_BXS	= Paths.get( "src/test/resources/test-bx-project/src/selectionRangeTest/selectionRange.bxs" );

	@TempDir
	Path						tempDir;

	@Test
	void initializeAdvertisesSelectionRangeProvider() throws Exception {
		InitializeParams params = new InitializeParams();
		params.setCapabilities( new ClientCapabilities() );
		params.setWorkspaceFolders( List.of() );

		InitializeResult result = new LanguageServer().initialize( params ).get();

		assertThat( result.getCapabilities().getSelectionRangeProvider().isLeft() ).isTrue();
		assertThat( result.getCapabilities().getSelectionRangeProvider().getLeft() ).isTrue();
	}

	@Test
	void functionCallExpandsThroughAssignmentStatementFunctionAndClass() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, HOVER_CLASS );

		// Line 34: "var result = getUser(1);" with the cursor on the "e" in getUser.
		// The call is the smallest node; its name is not a separate AST node.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 33, 22 ) );

		assertThat( ranges ).hasSize( 1 );
		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 33, 21, 33, 31 ), // getUser(1)
		    range( 33, 12, 33, 31 ), // result = getUser(1)
		    range( 33, 8, 33, 31 ),  // var result = getUser(1)
		    range( 32, 4, 36, 5 ),   // function caller() { ... }
		    range( 6, 0, 37, 1 )     // class { ... }
		).inOrder();
	}

	@Test
	void identifierExpandsThroughExpressionReturnFunctionAndClass() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, HOVER_CLASS );

		// Line 30: return "Hello, " & name; with the cursor on the "a" in name.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 29, 28 ) );

		assertThat( ranges ).hasSize( 1 );
		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 29, 27, 29, 31 ), // name
		    range( 29, 15, 29, 31 ), // "Hello, " & name
		    range( 29, 8, 29, 31 ),  // return "Hello, " & name
		    range( 28, 4, 30, 5 ),   // private function undocumentedFunction( ... ) { ... }
		    range( 6, 0, 37, 1 )     // class { ... }
		).inOrder();
	}

	@Test
	void memberAccessReceiverExpandsThroughCompleteExpression() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "memberAccessReceiver.bxs", "var x = foo.bar;" ) );

		// The cursor is on the first "o" in foo, not on a range boundary.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 9 ) );

		assertThat( ranges ).hasSize( 1 );
		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 0, 8, 0, 11 ), // foo
		    range( 0, 8, 0, 15 ), // foo.bar
		    range( 0, 4, 0, 15 ), // x = foo.bar
		    range( 0, 0, 0, 15 ), // var x = foo.bar
		    range( 0, 0, 0, 16 )  // script, including the semicolon
		).inOrder();
		assertStrictlyNested( ranges.get( 0 ) );
	}

	@Test
	void memberAccessPropertyExpandsThroughCompleteExpression() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "memberAccessProperty.bxs", "var x = foo.bar;" ) );

		// The cursor is on the "a" in bar. The next step must include the receiver, not just .bar.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 13 ) );

		assertThat( ranges ).hasSize( 1 );
		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 0, 12, 0, 15 ), // bar
		    range( 0, 8, 0, 15 ),  // foo.bar
		    range( 0, 4, 0, 15 ),  // x = foo.bar
		    range( 0, 0, 0, 15 ),  // var x = foo.bar
		    range( 0, 0, 0, 16 )   // script, including the semicolon
		).inOrder();
		assertStrictlyNested( ranges.get( 0 ) );
	}

	@Test
	void memberAccessChainExpandsOneLinkAtATime() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "memberAccessChain.bxs", "var y = foo.bar.baz;" ) );

		// Cursor on foo, then bar, then baz. Each link only adds the parts to its left.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 9 ), new Position( 0, 13 ), new Position( 0, 17 ) );

		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 0, 8, 0, 11 ), // foo
		    range( 0, 8, 0, 15 ), // foo.bar
		    range( 0, 8, 0, 19 ), // foo.bar.baz
		    range( 0, 4, 0, 19 ), // y = foo.bar.baz
		    range( 0, 0, 0, 19 ), // var y = foo.bar.baz
		    range( 0, 0, 0, 20 )  // script
		).inOrder();
		assertThat( chain( ranges.get( 1 ) ) ).containsExactly(
		    range( 0, 12, 0, 15 ), // bar
		    range( 0, 8, 0, 15 ),  // foo.bar
		    range( 0, 8, 0, 19 ),  // foo.bar.baz
		    range( 0, 4, 0, 19 ),  // y = foo.bar.baz
		    range( 0, 0, 0, 19 ),  // var y = foo.bar.baz
		    range( 0, 0, 0, 20 )   // script
		).inOrder();
		assertThat( chain( ranges.get( 2 ) ) ).containsExactly(
		    range( 0, 16, 0, 19 ), // baz
		    range( 0, 8, 0, 19 ),  // foo.bar.baz
		    range( 0, 4, 0, 19 ),  // y = foo.bar.baz
		    range( 0, 0, 0, 19 ),  // var y = foo.bar.baz
		    range( 0, 0, 0, 20 )   // script
		).inOrder();
		for ( SelectionRange selection : ranges ) {
			assertStrictlyNested( selection );
		}
	}

	@Test
	void memberAccessCursorAtBoundariesPicksTheTouchedName() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "memberAccessBoundaries.bxs", "var x = foo.bar;" ) );

		// Before the f in foo, right after foo (before the dot), and right after bar (before the semicolon).
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 8 ), new Position( 0, 11 ), new Position( 0, 15 ) );

		assertThat( ranges.get( 0 ).getRange() ).isEqualTo( range( 0, 8, 0, 11 ) );  // foo
		assertThat( ranges.get( 1 ).getRange() ).isEqualTo( range( 0, 8, 0, 11 ) );  // foo
		assertThat( ranges.get( 2 ).getRange() ).isEqualTo( range( 0, 12, 0, 15 ) ); // bar
		for ( SelectionRange selection : ranges ) {
			assertThat( chain( selection ) ).contains( range( 0, 8, 0, 15 ) ); // foo.bar
			assertStrictlyNested( selection );
		}
	}

	@Test
	void safeNavigationMemberAccessStartsWithReceiver() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "safeNavigation.bxs", "var o = foo?.bar;" ) );

		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 9 ) );

		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 0, 8, 0, 11 ), // foo
		    range( 0, 8, 0, 16 ), // foo?.bar
		    range( 0, 4, 0, 16 ), // o = foo?.bar
		    range( 0, 0, 0, 16 ), // var o = foo?.bar
		    range( 0, 0, 0, 17 )  // script
		).inOrder();
		assertStrictlyNested( ranges.get( 0 ) );
	}

	@Test
	void arrayAccessExpandsFromReceiverAndFromIndex() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "arrayAccess.bxs", "var z = items[ i ];" ) );

		// Cursor on the t in items, then on i.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 9 ), new Position( 0, 15 ) );

		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 0, 8, 0, 13 ), // items
		    range( 0, 8, 0, 18 ), // items[ i ]
		    range( 0, 4, 0, 18 ), // z = items[ i ]
		    range( 0, 0, 0, 18 ), // var z = items[ i ]
		    range( 0, 0, 0, 19 )  // script
		).inOrder();
		assertThat( chain( ranges.get( 1 ) ) ).containsExactly(
		    range( 0, 15, 0, 16 ), // i
		    range( 0, 8, 0, 18 ),  // items[ i ]
		    range( 0, 4, 0, 18 ),  // z = items[ i ]
		    range( 0, 0, 0, 18 ),  // var z = items[ i ]
		    range( 0, 0, 0, 19 )   // script
		).inOrder();
		assertStrictlyNested( ranges.get( 0 ) );
		assertStrictlyNested( ranges.get( 1 ) );
	}

	@Test
	void methodCallExpandsFromReceiverNameAndArguments() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "methodCall.bxs", "var m = foo.bar( a, \"s\" );" ) );

		// Cursor on foo, on the method name bar, and inside the string argument.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 9 ), new Position( 0, 13 ), new Position( 0, 21 ) );

		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 0, 8, 0, 11 ), // foo
		    range( 0, 8, 0, 25 ), // foo.bar( a, "s" )
		    range( 0, 4, 0, 25 ), // m = foo.bar( a, "s" )
		    range( 0, 0, 0, 25 ), // var m = foo.bar( a, "s" )
		    range( 0, 0, 0, 26 )  // script
		).inOrder();
		assertThat( chain( ranges.get( 1 ) ) ).containsAtLeast(
		    range( 0, 12, 0, 15 ), // bar
		    range( 0, 8, 0, 25 )   // foo.bar( a, "s" )
		).inOrder();
		assertThat( ranges.get( 1 ).getRange() ).isEqualTo( range( 0, 12, 0, 15 ) );
		assertThat( chain( ranges.get( 2 ) ) ).containsExactly(
		    range( 0, 20, 0, 23 ), // "s"
		    range( 0, 8, 0, 25 ),  // foo.bar( a, "s" )
		    range( 0, 4, 0, 25 ),  // m = foo.bar( a, "s" )
		    range( 0, 0, 0, 25 ),  // var m = foo.bar( a, "s" )
		    range( 0, 0, 0, 26 )   // script
		).inOrder();
		for ( SelectionRange selection : ranges ) {
			assertStrictlyNested( selection );
		}
	}

	@Test
	void mixedCallMemberAndArrayChainStartsAtReceiver() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "mixedChain.bxs", "var n = obj.go( 1 ).next[ \"k\" ];" ) );

		// Cursor on obj, then inside the "k" key.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 9 ), new Position( 0, 27 ) );

		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 0, 8, 0, 11 ), // obj
		    range( 0, 8, 0, 19 ), // obj.go( 1 )
		    range( 0, 8, 0, 24 ), // obj.go( 1 ).next
		    range( 0, 8, 0, 31 ), // obj.go( 1 ).next[ "k" ]
		    range( 0, 4, 0, 31 ), // n = ...
		    range( 0, 0, 0, 31 ), // var n = ...
		    range( 0, 0, 0, 32 )  // script
		).inOrder();
		assertThat( chain( ranges.get( 1 ) ) ).containsExactly(
		    range( 0, 26, 0, 29 ), // "k"
		    range( 0, 8, 0, 31 ),  // obj.go( 1 ).next[ "k" ]
		    range( 0, 4, 0, 31 ),  // n = ...
		    range( 0, 0, 0, 31 ),  // var n = ...
		    range( 0, 0, 0, 32 )   // script
		).inOrder();
		assertStrictlyNested( ranges.get( 0 ) );
		assertStrictlyNested( ranges.get( 1 ) );
	}

	@Test
	void staticAccessAndStaticCallStartWithClassName() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "staticAccess.bxs", "var c = Foo::bar;\nvar d = Foo::go( 1 );" ) );

		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 9 ), new Position( 0, 14 ), new Position( 1, 9 ) );

		assertThat( chain( ranges.get( 0 ) ) ).containsAtLeast(
		    range( 0, 8, 0, 11 ), // Foo
		    range( 0, 8, 0, 16 ), // Foo::bar
		    range( 0, 4, 0, 16 ), // c = Foo::bar
		    range( 0, 0, 0, 16 )  // var c = Foo::bar
		).inOrder();
		assertThat( ranges.get( 0 ).getRange() ).isEqualTo( range( 0, 8, 0, 11 ) );
		assertThat( chain( ranges.get( 1 ) ) ).containsAtLeast(
		    range( 0, 13, 0, 16 ), // bar
		    range( 0, 8, 0, 16 )   // Foo::bar
		).inOrder();
		assertThat( ranges.get( 1 ).getRange() ).isEqualTo( range( 0, 13, 0, 16 ) );
		assertThat( chain( ranges.get( 2 ) ) ).containsAtLeast(
		    range( 1, 8, 1, 11 ), // Foo
		    range( 1, 8, 1, 20 ), // Foo::go( 1 )
		    range( 1, 4, 1, 20 ), // d = Foo::go( 1 )
		    range( 1, 0, 1, 20 )  // var d = Foo::go( 1 )
		).inOrder();
		assertThat( ranges.get( 2 ).getRange() ).isEqualTo( range( 1, 8, 1, 11 ) );
		for ( SelectionRange selection : ranges ) {
			assertStrictlyNested( selection );
		}
	}

	@Test
	void memberAccessOnCallResultAndInsideCallArgument() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "nestedCalls.bxs", "var f = getUser( 1 ).name;\nvar a = getUser( foo.bar );" ) );

		// Cursor on the 1 passed to getUser, then on foo inside the argument.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 17 ), new Position( 1, 18 ) );

		assertThat( chain( ranges.get( 0 ) ) ).containsAtLeast(
		    range( 0, 17, 0, 18 ), // 1
		    range( 0, 8, 0, 20 ),  // getUser( 1 )
		    range( 0, 8, 0, 25 ),  // getUser( 1 ).name
		    range( 0, 4, 0, 25 ),  // f = getUser( 1 ).name
		    range( 0, 0, 0, 25 )   // var f = getUser( 1 ).name
		).inOrder();
		assertThat( ranges.get( 0 ).getRange() ).isEqualTo( range( 0, 17, 0, 18 ) );
		assertThat( chain( ranges.get( 1 ) ) ).containsAtLeast(
		    range( 1, 17, 1, 20 ), // foo
		    range( 1, 17, 1, 24 ), // foo.bar
		    range( 1, 8, 1, 26 ),  // getUser( foo.bar )
		    range( 1, 4, 1, 26 ),  // a = getUser( foo.bar )
		    range( 1, 0, 1, 26 )   // var a = getUser( foo.bar )
		).inOrder();
		assertThat( ranges.get( 1 ).getRange() ).isEqualTo( range( 1, 17, 1, 20 ) );
		assertStrictlyNested( ranges.get( 0 ) );
		assertStrictlyNested( ranges.get( 1 ) );
	}

	@Test
	void memberAccessChainSpanningLinesStartsAtReceiver() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "multiLineChain.bxs", "var t = foo\n    .bar\n    .baz();" ) );

		// Cursor on the a in bar, on the second line.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 1, 6 ) );

		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 1, 5, 1, 8 ),  // bar
		    range( 0, 8, 1, 8 ),  // foo .bar
		    range( 0, 8, 2, 10 ), // foo .bar .baz()
		    range( 0, 4, 2, 10 ), // t = ...
		    range( 0, 0, 2, 10 ), // var t = ...
		    range( 0, 0, 2, 11 )  // script
		).inOrder();
		assertStrictlyNested( ranges.get( 0 ) );
	}

	@Test
	void memberAccessInAnnotatedMethodDoesNotPullInDocComment() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "annotated.bx",
		    "class {\n\n\t/**\n\t * Loads the user.\n\t */\n\t@cached( true )\n\tfunction load() {\n\t\tvar x = foo.bar;\n\t}\n}\n" ) );

		// Line 8: "var x = foo.bar;" with the cursor on the first o in foo.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 7, 11 ) );

		// The function step starts at its annotation, as before this change; the doc comment
		// above it and the annotation are not merged into any of the expression steps.
		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 7, 10, 7, 13 ), // foo
		    range( 7, 10, 7, 17 ), // foo.bar
		    range( 7, 6, 7, 17 ),  // x = foo.bar
		    range( 7, 2, 7, 17 ),  // var x = foo.bar
		    range( 5, 1, 8, 2 ),   // @cached( true ) function load() { ... }
		    range( 0, 0, 9, 1 )    // class { ... }
		).inOrder();
		assertStrictlyNested( ranges.get( 0 ) );
	}

	@Test
	void nestedExpressionChainEachParentStrictlyContainsItsChild() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, SELECTION_BX );

		// Line 10: "var c = a - b;" with the cursor on "a".
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 9, 12 ) );

		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 9, 12, 9, 13 ), // a
		    range( 9, 12, 9, 17 ), // a - b
		    range( 9, 8, 9, 17 ),  // c = a - b
		    range( 9, 4, 9, 17 ),  // var c = a - b
		    range( 7, 1, 12, 1 ),  // function subtract( a, b ) { ... }
		    range( 6, 0, 13, 1 )   // class { ... }
		).inOrder();
		assertStrictlyNested( ranges.get( 0 ) );
	}

	@Test
	void scriptFileOmitsParentWithIdenticalRange() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, SELECTION_BXS );

		// Line 4: "var c = a + b;" with the cursor on "a". The script root spans exactly the
		// same text as the function, so it must not appear as a separate step.
		List<SelectionRange>		ranges	= request( svc, uri, new Position( 3, 12 ) );

		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 3, 12, 3, 13 ), // a
		    range( 3, 12, 3, 17 ), // a + b
		    range( 3, 8, 3, 17 ),  // c = a + b
		    range( 3, 4, 3, 17 ),  // var c = a + b
		    range( 0, 0, 6, 1 )    // function add( a, b ) { ... } (same range as the script root)
		).inOrder();
		assertStrictlyNested( ranges.get( 0 ) );
	}

	@Test
	void multipleCursorsReturnOneResultPerPositionInRequestOrder() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, HOVER_CLASS );

		List<SelectionRange>		ranges	= request( svc, uri,
		    new Position( 33, 22 ), // getUser(1)
		    new Position( 1, 3 ),   // inside the doc comment above the class: no AST node
		    new Position( 29, 28 )  // name
		);

		assertThat( ranges ).hasSize( 3 );
		assertThat( ranges.get( 0 ).getRange() ).isEqualTo( range( 33, 21, 33, 31 ) );
		assertCaretOnly( ranges.get( 1 ), new Position( 1, 3 ) );
		assertThat( ranges.get( 2 ).getRange() ).isEqualTo( range( 29, 27, 29, 31 ) );
	}

	@Test
	void emptyFileReturnsCaretOnlyRange() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "empty.bxs", "" ) );

		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 0 ) );

		assertThat( ranges ).hasSize( 1 );
		assertCaretOnly( ranges.get( 0 ), new Position( 0, 0 ) );
	}

	@Test
	void incompleteFileReturnsUsableResultWithoutFailing() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "incomplete.bxs", "function broken( a, b {\n\tvar c = a +\n" ) );

		List<SelectionRange>		ranges	= request( svc, uri, new Position( 1, 6 ), new Position( 0, 3 ) );

		// The parser may or may not recover a partial tree; either way every cursor gets a
		// well-formed answer instead of an error.
		assertThat( ranges ).hasSize( 2 );
		for ( SelectionRange selection : ranges ) {
			assertStrictlyNested( selection );
		}
	}

	@Test
	void whitespaceOnlyFileReturnsCaretOnlyRange() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "whitespace.bxs", "   \n\n\t\n" ) );

		List<SelectionRange>		ranges	= request( svc, uri, new Position( 0, 1 ), new Position( 2, 1 ) );

		assertThat( ranges ).hasSize( 2 );
		assertCaretOnly( ranges.get( 0 ), new Position( 0, 1 ) );
		assertCaretOnly( ranges.get( 1 ), new Position( 2, 1 ) );
	}

	@Test
	void incompleteMemberArrayAndMethodAccessReturnUsableResults() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, write( "incompleteAccess.bxs", "var x = foo.bar.\nvar y = items[ 1\nvar z = obj.go( 1, " ) );

		// Half-typed member access, array access and method call: on each receiver and at the end of each line.
		List<SelectionRange>		ranges	= request( svc, uri,
		    new Position( 0, 9 ), new Position( 0, 16 ),
		    new Position( 1, 10 ), new Position( 1, 16 ),
		    new Position( 2, 9 ), new Position( 2, 19 ) );

		assertThat( ranges ).hasSize( 6 );
		for ( SelectionRange selection : ranges ) {
			assertStrictlyNested( selection );
		}
	}

	@Test
	void everyCursorPositionInSampleFilesGivesNestedChainStartingAtCursor() throws Exception {
		// Sweeps every line and column of real .bx and .bxs files, all sent as one multi-cursor request.
		// Every answer must be a chain that starts at the cursor and where each step contains the one before.
		Path memberAccess = write( "memberAccessSweep.bxs",
		    "var x = foo.bar;\nvar first = data.items[ 1 ].name;\nvar label = Formatter::upper( user.name );\n"
		        + "var chained = builder\n    .withName( \"Ann\" )\n    .build();\n"
		        + "var total = orders[ 1 ].lines.sum( ( line ) => line.price * line.qty );\n" );

		for ( Path file : List.of( HOVER_CLASS, SELECTION_BX, SELECTION_BXS, memberAccess ) ) {
			BoxLangTextDocumentService	svc			= new BoxLangTextDocumentService();
			String						uri			= open( svc, file );
			String[]					lines		= Files.readString( file ).split( "\n", -1 );

			List<Position>				positions	= new ArrayList<>();
			for ( int line = 0; line < lines.length; line++ ) {
				for ( int character = 0; character <= lines[ line ].length(); character++ ) {
					positions.add( new Position( line, character ) );
				}
			}

			List<SelectionRange> ranges = request( svc, uri, positions.toArray( new Position[ 0 ] ) );

			assertThat( ranges ).hasSize( positions.size() );
			for ( int i = 0; i < positions.size(); i++ ) {
				Position	cursor	= positions.get( i );
				Range		first	= ranges.get( i ).getRange();
				assertWithMessage( "%s at %s", file.getFileName(), cursor ).that( compare( first.getStart(), cursor ) ).isAtMost( 0 );
				assertWithMessage( "%s at %s", file.getFileName(), cursor ).that( compare( first.getEnd(), cursor ) ).isAtLeast( 0 );
				assertStrictlyNested( ranges.get( i ) );
			}
		}
	}

	@Test
	void unsavedEditsAreUsedInsteadOfFileOnDisk() throws Exception {
		Path							file	= write( "unsaved.bxs", "var x = 1;" );
		BoxLangTextDocumentService		svc		= new BoxLangTextDocumentService();
		String							uri		= open( svc, file );

		// Replace the text in the editor without saving. Column 21 only exists in the new text.
		VersionedTextDocumentIdentifier	doc		= new VersionedTextDocumentIdentifier( uri, 2 );
		svc.didChange( new DidChangeTextDocumentParams( doc, List.of( new TextDocumentContentChangeEvent( "var longerName = 1 + 2;" ) ) ) );

		List<SelectionRange> ranges = request( svc, uri, new Position( 0, 21 ) );

		assertThat( Files.readString( file ) ).isEqualTo( "var x = 1;" );
		assertThat( chain( ranges.get( 0 ) ) ).containsAtLeast(
		    range( 0, 21, 0, 22 ), // 2
		    range( 0, 17, 0, 22 )  // 1 + 2
		).inOrder();
		assertThat( ranges.get( 0 ).getRange() ).isEqualTo( range( 0, 21, 0, 22 ) );
	}

	@Test
	void receiverStretchNeverRepeatsARangeOrBreaksContainment() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		// Bare access statements, where the stretched access can cover exactly the same text as its statement.
		String						uri		= open( svc, write( "bareAccess.bxs", "foo.bar;\nobj.go( 1 );\nitems[ 1 ];\nFoo::bar;\nreturn a.b;" ) );

		List<SelectionRange>		ranges	= request( svc, uri,
		    new Position( 0, 1 ), new Position( 0, 5 ),
		    new Position( 1, 1 ), new Position( 1, 5 ), new Position( 1, 9 ),
		    new Position( 2, 1 ), new Position( 2, 8 ),
		    new Position( 3, 1 ), new Position( 3, 6 ),
		    new Position( 4, 8 ), new Position( 4, 10 ) );

		assertThat( ranges ).hasSize( 11 );
		for ( SelectionRange selection : ranges ) {
			assertStrictlyNested( selection );
		}
		assertThat( chain( ranges.get( 0 ) ).subList( 0, 2 ) ).containsExactly(
		    range( 0, 0, 0, 3 ), // foo
		    range( 0, 0, 0, 7 )  // foo.bar
		).inOrder();
		assertThat( chain( ranges.get( 2 ) ).subList( 0, 2 ) ).containsExactly(
		    range( 1, 0, 1, 3 ),  // obj
		    range( 1, 0, 1, 11 )  // obj.go( 1 )
		).inOrder();
		assertThat( chain( ranges.get( 9 ) ).subList( 0, 2 ) ).containsExactly(
		    range( 4, 7, 4, 8 ), // a
		    range( 4, 7, 4, 10 ) // a.b
		).inOrder();
	}

	@Test
	void unsavedEditsAreUsedForTicketExampleAndMemberAccess() throws Exception {
		BoxLangTextDocumentService	svc		= new BoxLangTextDocumentService();
		String						uri		= open( svc, SELECTION_BX );
		List<String>				lines	= new ArrayList<>( List.of( Files.readString( SELECTION_BX ).split( "\n", -1 ) ) );

		// The ticket's manual check: change line 10 to "var c = a - b - 1;" without saving, cursor on "1".
		lines.set( 9, "    var c = a - b - 1;" );
		svc.didChange( new DidChangeTextDocumentParams( new VersionedTextDocumentIdentifier( uri, 2 ),
		    List.of( new TextDocumentContentChangeEvent( String.join( "\n", lines ) ) ) ) );

		List<SelectionRange> ranges = request( svc, uri, new Position( 9, 20 ) );
		assertThat( chain( ranges.get( 0 ) ) ).containsExactly(
		    range( 9, 20, 9, 21 ), // 1
		    range( 9, 12, 9, 21 ), // a - b - 1
		    range( 9, 8, 9, 21 ),  // c = a - b - 1
		    range( 9, 4, 9, 21 ),  // var c = a - b - 1
		    range( 7, 1, 12, 1 ),  // function subtract( a, b ) { ... }
		    range( 6, 0, 13, 1 )   // class { ... }
		).inOrder();

		// Member access typed into the editor but never saved also starts at its receiver.
		lines.set( 9, "    var c = a.total - b;" );
		svc.didChange( new DidChangeTextDocumentParams( new VersionedTextDocumentIdentifier( uri, 3 ),
		    List.of( new TextDocumentContentChangeEvent( String.join( "\n", lines ) ) ) ) );

		ranges = request( svc, uri, new Position( 9, 12 ) );
		assertThat( chain( ranges.get( 0 ) ).subList( 0, 3 ) ).containsExactly(
		    range( 9, 12, 9, 13 ), // a
		    range( 9, 12, 9, 19 ), // a.total
		    range( 9, 12, 9, 23 )  // a.total - b
		).inOrder();
		assertStrictlyNested( ranges.get( 0 ) );
		assertThat( Files.readString( SELECTION_BX ) ).contains( "var c = a - b;" );
	}

	private Path write( String name, String content ) throws Exception {
		Path file = tempDir.resolve( name );
		Files.writeString( file, content );
		return file;
	}

	private static String open( BoxLangTextDocumentService svc, Path file ) throws Exception {
		String uri = file.toUri().toString();
		svc.didOpen( new DidOpenTextDocumentParams( new TextDocumentItem( uri, "boxlang", 1, Files.readString( file ) ) ) );
		return uri;
	}

	private static List<SelectionRange> request( BoxLangTextDocumentService svc, String uri, Position... positions ) throws Exception {
		return svc.selectionRange( new SelectionRangeParams( new TextDocumentIdentifier( uri ), List.of( positions ) ) ).get();
	}

	// Flattens a selection chain into its ranges, innermost first.
	private static List<Range> chain( SelectionRange selection ) {
		List<Range> ranges = new ArrayList<>();
		for ( SelectionRange current = selection; current != null; current = current.getParent() ) {
			ranges.add( current.getRange() );
		}
		return ranges;
	}

	private static void assertStrictlyNested( SelectionRange selection ) {
		List<Range> ranges = chain( selection );
		for ( int i = 1; i < ranges.size(); i++ ) {
			Range	child	= ranges.get( i - 1 );
			Range	parent	= ranges.get( i );
			assertThat( parent ).isNotEqualTo( child );
			assertThat( compare( parent.getStart(), child.getStart() ) ).isAtMost( 0 );
			assertThat( compare( parent.getEnd(), child.getEnd() ) ).isAtLeast( 0 );
		}
	}

	private static void assertCaretOnly( SelectionRange selection, Position caret ) {
		assertThat( selection.getRange() ).isEqualTo( new Range( caret, caret ) );
		assertThat( selection.getParent() ).isNull();
	}

	private static int compare( Position a, Position b ) {
		return a.getLine() != b.getLine() ? Integer.compare( a.getLine(), b.getLine() ) : Integer.compare( a.getCharacter(), b.getCharacter() );
	}

	private static Range range( int startLine, int startChar, int endLine, int endChar ) {
		return new Range( new Position( startLine, startChar ), new Position( endLine, endChar ) );
	}
}
