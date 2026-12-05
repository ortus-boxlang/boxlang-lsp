package ortus.boxlang.lsp;

import static com.google.common.truth.Truth.assertThat;

import java.util.List;
import java.util.Optional;

import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.Test;

import ortus.boxlang.compiler.ast.Point;
import ortus.boxlang.compiler.ast.expression.BoxFQN;
import ortus.boxlang.compiler.ast.expression.BoxIdentifier;
import ortus.boxlang.compiler.ast.expression.BoxMethodInvocation;
import ortus.boxlang.compiler.ast.expression.BoxStringLiteral;
import ortus.boxlang.compiler.ast.statement.BoxAnnotation;
import ortus.boxlang.compiler.ast.statement.BoxProperty;
import ortus.boxlang.lsp.workspace.BLASTTools;

class BLASTToolsTest extends BaseTest {

	@Test
	void optionalNodeValuesUseSemanticValuesWhenSourceTextIsMissing() {
		BoxIdentifier		identifier	= new BoxIdentifier( "field", null, null );
		BoxMethodInvocation	method		= new BoxMethodInvocation( identifier, new BoxIdentifier( "object", null, null ), List.of(), null, null );
		BoxFQN				key			= new BoxFQN( "name", null, null );
		BoxStringLiteral	value		= new BoxStringLiteral( "field", null, null );
		BoxAnnotation		annotation	= new BoxAnnotation( key, value, null, null );
		BoxProperty			property	= new BoxProperty( List.of( annotation ), List.of(), List.of(), null, null );

		assertThat( BLASTTools.getSourceText( identifier ) ).isEqualTo( Optional.empty() );
		assertThat( BLASTTools.getName( identifier ) ).isEqualTo( Optional.of( "field" ) );
		assertThat( BLASTTools.getName( method ) ).isEqualTo( Optional.of( "field" ) );
		assertThat( BLASTTools.getValue( key ) ).isEqualTo( Optional.of( "name" ) );
		assertThat( BLASTTools.getValue( value ) ).isEqualTo( Optional.of( "field" ) );
		assertThat( BLASTTools.getAnnotationName( annotation ) ).isEqualTo( Optional.of( "name" ) );
		assertThat( BLASTTools.getAnnotationValue( annotation ) ).isEqualTo( Optional.of( "field" ) );
		assertThat( BLASTTools.getPropertyName( property ) ).isEqualTo( Optional.of( "field" ) );
	}

	@Test
	void positionToUtf16RangeWidensColumnsThatFollowSupplementaryCharacters() {
		String	rocket		= "\uD83D\uDE80";

		// Import spanning two lines, with a supplementary character ahead of each end of the range
		String	multiLine	= "/* " + rocket + " */import\n  java:java.util.ArrayList /* " + rocket + " */;\nvar answer = 42;\n";
		assertThat( BLASTTools.positionToUtf16Range( parserPosition( 1, 7, 2, 35 ), multiLine ) )
		    .isEqualTo( new Range( new Position( 0, 8 ), new Position( 1, 36 ) ) );
		assertThat( textIn( multiLine, BLASTTools.positionToUtf16Range( parserPosition( 1, 7, 2, 35 ), multiLine ) ) )
		    .isEqualTo( "import\n  java:java.util.ArrayList /* " + rocket + " */;" );

		// Characters on earlier lines must not shift a later line, including across CRLF endings
		String crlf = "/* " + rocket + rocket + " */\r\n\t/* " + rocket + " */import java:java.util.ArrayList;\r\nvar answer = 42;\r\n";
		assertThat( BLASTTools.positionToUtf16Range( parserPosition( 2, 8, 2, 40 ), crlf ) )
		    .isEqualTo( new Range( new Position( 1, 9 ), new Position( 1, 41 ) ) );

		// The parser does not count a leading byte order mark as a column
		String withByteOrderMark = "\uFEFF" + rocket + "import java:java.util.ArrayList;\n";
		assertThat( BLASTTools.positionToUtf16Range( parserPosition( 1, 1, 1, 33 ), withByteOrderMark ) )
		    .isEqualTo( new Range( new Position( 0, 2 ), new Position( 0, 34 ) ) );

		// Characters inside the Basic Multilingual Plane are one column in both encodings
		String basicPlaneOnly = "/* \u00E9\u4E2D keep */import java:java.util.ArrayList;\n";
		assertThat( BLASTTools.positionToUtf16Range( parserPosition( 1, 13, 1, 45 ), basicPlaneOnly ) )
		    .isEqualTo( new Range( new Position( 0, 13 ), new Position( 0, 45 ) ) );
	}

	private static ortus.boxlang.compiler.ast.Position parserPosition( int startLine, int startColumn, int endLine, int endColumn ) {
		return new ortus.boxlang.compiler.ast.Position( new Point( startLine, startColumn ), new Point( endLine, endColumn ) );
	}

	private static String textIn( String source, Range range ) {
		String[] lines = source.split( "\n", -1 );
		if ( range.getStart().getLine() == range.getEnd().getLine() ) {
			return lines[ range.getStart().getLine() ].substring( range.getStart().getCharacter(), range.getEnd().getCharacter() );
		}
		return lines[ range.getStart().getLine() ].substring( range.getStart().getCharacter() ) + "\n"
		    + lines[ range.getEnd().getLine() ].substring( 0, range.getEnd().getCharacter() );
	}
}
