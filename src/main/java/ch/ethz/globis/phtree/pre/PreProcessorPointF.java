/*
 * Copyright 2011-2016 ETH Zurich. All Rights Reserved.
 *
 * This software is the proprietary information of ETH Zurich.
 * Use is subject to license terms.
 */
package ch.ethz.globis.phtree.pre;

import ch.ethz.globis.phtree.util.BitTools;

/**
 * Interface for preprocessors for point data in floating point format.
 */
public interface PreProcessorPointF {
	
	/**
	 * 
	 * @param raw raw data (input)
	 * @param pre pre-processed data (output, must be non-null and same size as input array)
	 */
	public void pre(double[] raw, long[] pre);
	
	
	/**
	 * @param pre pre-processed data (input). This array may be longer than the output array, additional values
	 *            must be ignored.
	 * @param post post-processed data (output, must be non-null)
	 */
	public void post(long[] pre, double[] post);
	
	
	/**
	 * 
	 * @param raw raw data (input)
	 * @return pre-processed data (output, must be non-null and same size as input array)
	 */
	public long pre(double raw);
	
	
	/**
	 * @param pre pre-processed data (input)
	 * @return post-processed data (output, must be non-null and same size as input array)
	 */
	public double post(long pre);

	default double[] post(long[] point) {
		double[] d = new double[point.length];
		for (int i = 0; i < d.length; i++) {
			d[i] = post(point[i]);
		}
		return d;
	}

	/**
	 * Preprocessor with IEEE conversion. This maintains full precision including infinity.
	 */
	public class IEEE implements PreProcessorPointF {
		@Override
		public void pre(double[] raw, long[] pre) {
			for (int d=0; d<raw.length; d++) {
				pre[d] = BitTools.toSortableLong(raw[d]);
			}
		}

		@Override
		public void post(long[] pre, double[] post) {
			for (int d=0; d<post.length; d++) {
				post[d] = BitTools.toDouble(pre[d]);
			}
		}

		@Override
		public long pre(double raw) {
			return BitTools.toSortableLong(raw);
		}

		@Override
		public double post(long pre) {
			return BitTools.toDouble(pre);
		}
	}

	
	/**
	 * Preprocessing by multiplication with constant.
	 */
	public class Multiply implements PreProcessorPointF {

		private final double preMult;
		private final double postMult;
		
		public Multiply(double multiplyer) {
			preMult = multiplyer;
			postMult = 1./multiplyer;
		}
		
		@Override
		public void pre(double[] raw, long[] pre) {
			for (int d=0; d<raw.length; d++) {
				pre[d] = (long) (raw[d] * preMult);
			}
		}

		@Override
		public void post(long[] pre, double[] post) {
			for (int d=0; d<post.length; d++) {
				post[d] = pre[d] * postMult;
			}
		}

		@Override
		public long pre(double raw) {
			return (long) (raw * preMult);
		}

		@Override
		public double post(long pre) {
			return pre * postMult;
		}
	}

}
